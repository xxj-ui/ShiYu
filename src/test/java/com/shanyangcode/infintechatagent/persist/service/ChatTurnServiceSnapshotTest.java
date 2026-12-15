package com.shanyangcode.infintechatagent.persist.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shanyangcode.infintechatagent.config.ChatMemoryConfig;
import com.shanyangcode.infintechatagent.memory.TurnContext;
import com.shanyangcode.infintechatagent.memory.env.ClientEnv;
import com.shanyangcode.infintechatagent.memory.window.StoredMessage;
import com.shanyangcode.infintechatagent.memory.window.WindowSnapshotCache;
import com.shanyangcode.infintechatagent.persist.mapper.ChatSessionMapper;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 轮末快照写入的边界：FAQ 直答 / 澄清短路没走 AiServices（也就没触发 WindowChatMemory 组装窗口），
 * 此时 ctx.window() 为 null —— 不能写快照，否则会把历史窗口截成只有本轮一条。
 */
class ChatTurnServiceSnapshotTest {

    private WindowSnapshotCache snapshotCache;
    private ChatMessagePersistService persistService;
    private ChatTurnService service;

    @BeforeEach
    void setUp() {
        ChatSessionMapper sessionMapper = mock(ChatSessionMapper.class);
        persistService = mock(ChatMessagePersistService.class);
        snapshotCache = mock(WindowSnapshotCache.class);
        when(sessionMapper.completeTurn(anyLong(), anyLong(), anyInt())).thenReturn(1);
        service = new ChatTurnService(sessionMapper, persistService, snapshotCache, new ChatMemoryConfig(), new ObjectMapper());
    }

    private static TurnContext directAnswerContext(long sessionId) {
        TurnContext ctx = new TurnContext(1L, sessionId, ClientEnv.defaults(), 0, 1, System.currentTimeMillis());
        ctx.getBuffer().add(new UserMessage("客服电话是多少"));
        ctx.getBuffer().add(new AiMessage("人工客服热线：400-800-1234"));
        return ctx;
    }

    @Test
    @DisplayName("未组装窗口（FAQ 直答）→ 不写快照，历史窗口不被截断")
    void skipsSnapshotWhenWindowNotAttached() {
        service.finish(directAnswerContext(301L));

        verify(snapshotCache, never()).put(anyString(), anyLong(), anyString(), anyList(), anyLong());
        verify(persistService).persistAll(anyList());
    }

    @Test
    @DisplayName("已组装窗口（正常轮）→ 正常写快照")
    void writesSnapshotWhenWindowAttached() {
        TurnContext ctx = directAnswerContext(302L);
        ctx.attachWindow(List.of(
                new StoredMessage(1L, StoredMessage.ROLE_USER, "上一轮提问"),
                new StoredMessage(2L, StoredMessage.ROLE_AI, "上一轮回答")));

        service.finish(ctx);

        verify(snapshotCache).put(anyString(), anyLong(), anyString(), anyList(), anyLong());
    }
}
