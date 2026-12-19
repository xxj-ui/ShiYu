package com.shanyangcode.infintechatagent.guardrail;

import com.shanyangcode.infintechatagent.memory.TurnContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OutputGuardTest {

    private static TurnContext ctx() {
        return new TurnContext(1L, 10L, null, 0, 1, System.currentTimeMillis());
    }

    @Test
    @DisplayName("PII 脱敏：手机号/身份证/银行卡/邮箱，不误伤订单号与工单号")
    void masksPii() {
        assertEquals("联系 138****1234 即可", PiiMasker.mask("联系 13800001234 即可"));
        assertEquals("身份证 110***123X", PiiMasker.mask("身份证 11010119900101123X"));
        assertEquals("卡 6222****7890", PiiMasker.mask("卡 6222021234567890"));
        assertTrue(PiiMasker.mask("邮箱 abc@example.com").contains("a***@example.com"));
        assertEquals("订单 SO20261208001 工单 SY-20261213-0007 未变",
                PiiMasker.mask("订单 SO20261208001 工单 SY-20261213-0007 未变"));
    }

    @Test
    @DisplayName("未成功调 createTicket 却声称已受理/已建单 → 整段替换为兜底文案")
    void blocksFalseClaim() {
        TurnContext c = ctx();
        OutputGuard.Result r = OutputGuard.sanitize("已为您登记售后工单，请耐心等待。", c, "帮我建单");
        assertTrue(r.blocked());
        assertTrue(r.rules().contains("claim"));
        assertTrue(r.text().contains("还没有创建成功"));

        TurnContext ok = ctx();
        ok.recordToolCall("createTicket", true, 20);
        OutputGuard.Result passed = OutputGuard.sanitize("已为您登记售后工单，工单号 SY-20261213-0007。", ok, "帮我建单");
        assertFalse(passed.blocked());
        assertTrue(passed.text().contains("已为您登记"));
    }

    @Test
    @DisplayName("工单号只能来自本轮工具返回值或用户消息")
    void guardsTicketNumbers() {
        TurnContext c = ctx();
        OutputGuard.Result unknown = OutputGuard.sanitize("你的工单 SY-20269999-0001 正在处理。", c, "查一下进度");
        assertTrue(unknown.text().contains("（工单号待确认）"), unknown.text());
        assertTrue(unknown.rules().contains("ticket_no"));

        c.recordTicketNo("SY-20261213-0007");
        OutputGuard.Result known = OutputGuard.sanitize("你的工单 SY-20261213-0007 正在处理。", c, "查一下进度");
        assertTrue(known.text().contains("SY-20261213-0007"));
        assertFalse(known.rules().contains("ticket_no"));

        OutputGuard.Result fromUser = OutputGuard.sanitize("未查到工单 SY-20261213-0077。", ctx(), "咨询 SY-20261213-0077");
        assertTrue(fromUser.text().contains("SY-20261213-0077"));
    }

    @Test
    @DisplayName("禁用措辞被替换")
    void replacesBannedPhrases() {
        OutputGuard.Result r = OutputGuard.sanitize("我是AI，我没有权限处理。", ctx(), "hi");
        assertFalse(r.text().contains("我是AI"));
        assertFalse(r.text().contains("我没有权限"));
        assertTrue(r.rules().contains("banned"));
    }

    @Test
    @DisplayName("流式护栏：跨 chunk 的手机号被拼接识别并脱敏")
    void masksPhoneAcrossChunks() {
        List<String> out = OutputGuard.guardFlux(
                Flux.just("您的手机号是 138", "00001234，", "请查收。"), ctx(), "我手机号多少").collectList().block();
        String joined = String.join("", out);
        assertTrue(joined.contains("138****1234"), joined);
        assertFalse(joined.contains("13800001234"));
    }

    @Test
    @DisplayName("流式护栏：声称已受理时截停并只输出一次兜底文案")
    void blocksClaimInStream() {
        List<String> out = OutputGuard.guardFlux(
                Flux.just("已为您登记", "工单，稍后联系。", "后续请等待。"), ctx(), "帮我建单").collectList().block();
        String joined = String.join("", out);
        assertTrue(joined.contains("还没有创建成功"), joined);
        assertFalse(joined.contains("已为您登记"), joined);
        assertEquals(1, out.stream().filter(s -> s.contains("还没有创建成功")).count());
    }
}
