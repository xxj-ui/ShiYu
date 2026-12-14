package com.shanyangcode.infintechatagent.persist;

import com.shanyangcode.infintechatagent.model.dto.ChatRequest;
import com.shanyangcode.infintechatagent.persist.service.ChatTurnService;
import com.shanyangcode.infintechatagent.memory.TurnContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * 轮开始链路真库验证：ensureSession → beginTurn 原子分配轮号。
 * 用来复现 /api/chat 的 500（控制器第一句就是 begin）。
 */
@Tag("integration")
@SpringBootTest
class ChatTurnBeginIT {

    private static final long USER_ID = 900_101L;
    private static final long SESSION_ID = 900_102L;

    @Autowired
    private ChatTurnService chatTurnService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM chat_message WHERE user_id = ?", USER_ID);
        jdbcTemplate.update("DELETE FROM chat_session WHERE user_id = ?", USER_ID);
    }

    @Test
    @DisplayName("首次 begin 分配第 1 轮，第二次分配第 2 轮")
    void allocatesTurnNumbers() {
        ChatRequest request = new ChatRequest();
        request.setUserId(USER_ID);
        request.setSessionId(SESSION_ID);
        request.setPrompt("第一问");

        TurnContext first = chatTurnService.begin(request, "curl/8.4.0", "zh-CN");
        assertNotNull(first.getVersion());
        assertEquals(1, first.getTurnNo());

        TurnContext second = chatTurnService.begin(request, "curl/8.4.0", "zh-CN");
        assertEquals(2, second.getTurnNo());
    }
}
