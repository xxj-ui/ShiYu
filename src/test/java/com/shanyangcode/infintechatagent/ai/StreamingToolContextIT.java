package com.shanyangcode.infintechatagent.ai;

import com.shanyangcode.infintechatagent.memory.TurnContext;
import com.shanyangcode.infintechatagent.memory.TurnContextHolder;
import com.shanyangcode.infintechatagent.model.dto.ChatRequest;
import com.shanyangcode.infintechatagent.persist.service.ChatTurnService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 流式入口下工具能否看到轮上下文（真模型 + 真库）。
 *
 * <p>这条用例来自线上复现：{@code /streamChat} 里工具在模型客户端线程上跑，
 * ThreadLocal 丢失后 ProfileTool 回「保存失败：缺少会话上下文」。修法是
 * {@link TurnBoundTools} 按 memoryId 借回上下文，这里用同一条链路验证。
 */
@Tag("integration")
@SpringBootTest
class StreamingToolContextIT {

    private static final long USER_ID = 900_301L;
    private static final long SESSION_ID = 900_302L;

    @Autowired
    private AiChat aiChat;

    @Autowired
    private ChatTurnService chatTurnService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @AfterEach
    void cleanUp() {
        TurnContextHolder.clear(USER_ID + ":" + SESSION_ID);
        jdbcTemplate.update("DELETE FROM user_profile WHERE user_id = ?", USER_ID);
        jdbcTemplate.update("DELETE FROM chat_message WHERE user_id = ?", USER_ID);
        jdbcTemplate.update("DELETE FROM chat_session WHERE user_id = ?", USER_ID);
    }

    @Test
    @DisplayName("流式回答里模型调用 save_profile：档案真写进库，且没报缺少上下文")
    void streamingToolSeesTurnContext() {
        ChatRequest request = new ChatRequest();
        request.setUserId(USER_ID);
        request.setSessionId(SESSION_ID);
        request.setPrompt("请调用 save_profile 工具，把我这条记进档案：偏好 = 回答只给结论，不要过程。记完回一句「已记住」。");

        TurnContext ctx = chatTurnService.begin(request, "probe/1.0", "zh-CN");
        TurnContextHolder.set(ctx);

        List<String> tokens = aiChat.streamChat(ctx.memoryId(), request.getPrompt())
                .collectList()
                .block(Duration.ofSeconds(180));

        String answer = tokens == null ? "" : String.join("", tokens);
        assertFalse(answer.isBlank(), "流式回答不该为空");
        assertFalse(answer.contains("缺少会话上下文"), "工具又拿不到轮上下文了：" + answer);

        Integer rows = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM user_profile WHERE user_id = ?", Integer.class, USER_ID);
        assertEquals(1, rows, "档案应写入一行，实际回答：" + answer);

        String content = jdbcTemplate.queryForObject(
                "SELECT content FROM user_profile WHERE user_id = ?", String.class, USER_ID);
        assertTrue(content.contains("结论"), "写入内容异常：" + content);
    }
}
