package com.shanyangcode.infintechatagent.guardrail;

import com.shanyangcode.infintechatagent.memory.TurnContext;
import com.shanyangcode.infintechatagent.persist.entity.ChatMessageEntity;
import com.shanyangcode.infintechatagent.persist.mapper.ChatMessageMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ConsentGuardTest {

    private static final long USER = 1L;
    private static final long SESSION = 10L;

    private ChatMessageMapper mapper;
    private ConsentGuard guard;
    private TurnContext ctx;

    @BeforeEach
    void setUp() {
        mapper = mock(ChatMessageMapper.class);
        guard = new ConsentGuard(mapper);
        ctx = new TurnContext(USER, SESSION, null, 0, 2, System.currentTimeMillis());
    }

    private static ChatMessageEntity row(String role, String content) {
        ChatMessageEntity e = new ChatMessageEntity();
        e.setRole(role);
        e.setContent(content);
        return e;
    }

    private void stub(ChatMessageEntity... rows) {
        when(mapper.selectRecent(anyLong(), anyLong(), anyInt())).thenReturn(List.of(rows));
    }

    @Test
    @DisplayName("上轮复述确认 + 本轮明确同意 → 放行")
    void allowsAfterExplicitConsent() {
        stub(row("user", "对，帮我提交吧，回访电话 13800001234"),
                row("ai", "为您复述：问题描述加湿器漏水，关联订单 SO20261208001，回访电话 138****1234。请确认是否为您提交售后工单？"),
                row("user", "我买的加湿器漏水了"),
                row("ai", "好的"));
        assertTrue(guard.allows(ctx));
    }

    @Test
    @DisplayName("本轮没有同意（同轮直接调用）→ 拒绝")
    void rejectsWithoutPreviousConfirmation() {
        stub(row("user", "我买的加湿器漏水了，我想退货"), row("ai", "好的，请稍等"));
        assertFalse(guard.allows(ctx));
    }

    @Test
    @DisplayName("上一轮没有复述确认（不是询问建单）→ 拒绝")
    void rejectsWhenPreviousAiDidNotAsk() {
        stub(row("user", "同意"), row("ai", "退货政策是 7 天无理由退货"), row("user", "哦"));
        assertFalse(guard.allows(ctx));
    }

    @Test
    @DisplayName("本轮用户明确否定 → 拒绝")
    void rejectsNegation() {
        stub(row("user", "先不提交了，我再考虑下"),
                row("ai", "为您复述：问题描述漏水，关联订单 SO20261208001，联系方式 138****1234。请确认是否提交售后工单？"),
                row("user", "漏水了"));
        assertFalse(guard.allows(ctx));
    }

    @Test
    @DisplayName("读不到消息或查询异常 → fail-closed")
    void failsClosed() {
        when(mapper.selectRecent(anyLong(), anyLong(), anyInt())).thenReturn(List.of());
        assertFalse(guard.allows(ctx));
        when(mapper.selectRecent(anyLong(), anyLong(), anyInt())).thenThrow(new RuntimeException("db down"));
        assertFalse(guard.allows(ctx));
    }
}
