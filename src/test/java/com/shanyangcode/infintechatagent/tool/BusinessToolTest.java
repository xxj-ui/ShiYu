package com.shanyangcode.infintechatagent.tool;

import com.shanyangcode.infintechatagent.business.BusinessException;
import com.shanyangcode.infintechatagent.business.BusinessFailure;
import com.shanyangcode.infintechatagent.business.BusinessGateway;
import com.shanyangcode.infintechatagent.business.model.OrderDetail;
import com.shanyangcode.infintechatagent.business.model.OrderSummary;
import com.shanyangcode.infintechatagent.business.model.ProductInfo;
import com.shanyangcode.infintechatagent.business.model.TicketResult;
import com.shanyangcode.infintechatagent.business.model.TicketSummary;
import com.shanyangcode.infintechatagent.guardrail.ConsentGuard;
import com.shanyangcode.infintechatagent.memory.TurnContext;
import com.shanyangcode.infintechatagent.memory.TurnContextHolder;
import com.shanyangcode.infintechatagent.Monitor.ToolMetricsCollector;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 业务工具单测：参数默认值与钳制、空参数不穿透到网关、建单幂等与脱敏、失败文案。
 *
 * <p>对应 openspec: add-business-tools 第 2–4 组。工具返回的是给模型看的文字，
 * 所以断言文字里的关键字段与「不准出现」的内容（编造单号、完整手机号、已受理承诺）。
 */
class BusinessToolTest {

    private static final long USER_ID = 1L;
    private static final long SESSION_ID = 10L;

    private BusinessGateway gateway;
    private SimpleMeterRegistry meterRegistry;
    private ToolMetricsCollector toolMetrics;
    private ConsentGuard consentGuard;
    private BusinessTool tool;

    @BeforeEach
    void setUp() {
        gateway = mock(BusinessGateway.class);
        consentGuard = mock(ConsentGuard.class);
        when(consentGuard.allows(any())).thenReturn(true);
        meterRegistry = new SimpleMeterRegistry();
        toolMetrics = new ToolMetricsCollector(meterRegistry);
        tool = new BusinessTool(gateway, toolMetrics, consentGuard);
        TurnContextHolder.set(new TurnContext(USER_ID, SESSION_ID, null, 0, 1, System.currentTimeMillis()));
    }

    @AfterEach
    void tearDown() {
        TurnContextHolder.clear();
    }

    @Test
    @DisplayName("listMyOrders：不传参数用默认 30/5，limit 超上限被钳到 10")
    void listOrdersDefaultsAndClamp() {
        when(gateway.listOrders(anyString(), anyInt(), anyInt())).thenReturn(List.of(summary()));

        String text = tool.listMyOrders(null, null);
        verify(gateway).listOrders("1", 30, 5);
        assertTrue(text.contains("SO20261208001"), text);
        assertTrue(text.contains("¥199.00"), "金额两位小数：" + text);

        tool.listMyOrders(7, 50);
        verify(gateway).listOrders("1", 7, 10);
    }

    @Test
    @DisplayName("listMyOrders：没有订单时让模型追问，而不是猜")
    void listOrdersEmpty() {
        when(gateway.listOrders(anyString(), anyInt(), anyInt())).thenReturn(List.of());

        String text = tool.listMyOrders(30, 5);
        assertTrue(text.contains("没有查到订单"), text);
        assertTrue(text.contains("提供订单号"), "必须引导追问：" + text);
    }

    @Test
    @DisplayName("getOrder：订单号为空时直接回提示，不调网关")
    void getOrderBlank() {
        String text = tool.getOrder("  ");
        verifyNoInteractions(gateway);
        assertTrue(text.contains("请提供订单号"), text);
        assertTrue(text.contains("listMyOrders"), "应引导先列订单：" + text);
    }

    @Test
    @DisplayName("getOrder：正常渲染详情，失败转成可执行建议")
    void getOrderHappyAndFailure() {
        when(gateway.getOrder("1", "SO20261208001")).thenReturn(detail());
        String ok = tool.getOrder("SO20261208001");
        assertTrue(ok.contains("HUM-4L-WH"), ok);
        assertTrue(ok.contains("12 个月"), ok);
        assertTrue(ok.contains("顺丰"), ok);

        when(gateway.getOrder("1", "SO404")).thenThrow(new BusinessException(BusinessFailure.TIMEOUT));
        String timeout = tool.getOrder("SO404");
        assertTrue(timeout.contains("查询超时，可稍后重试"), timeout);
        assertTrue(timeout.contains("稍后再试"), "失败要带建议动作：" + timeout);
    }

    @Test
    @DisplayName("queryProduct：空关键词列出全部；正常结果含价格、库存与保修")
    void queryProductRules() {
        when(gateway.queryProduct("", null)).thenReturn(List.of(product()));
        String all = tool.queryProduct(" ", null);
        assertTrue(all.contains("¥199.00"), all);
        String nullKeyword = tool.queryProduct(null, null);
        assertTrue(nullKeyword.contains("商品查询结果"), nullKeyword);
        verify(gateway, times(2)).queryProduct("", null);

        when(gateway.queryProduct("加湿器", null)).thenReturn(List.of(product()));
        String text = tool.queryProduct("加湿器", null);
        assertTrue(text.contains("¥199.00"), text);
        assertTrue(text.contains("有货"), text);
        assertTrue(text.contains("12 个月"), text);
        assertFalse(text.contains("成本"), "不能出现成本类字段：" + text);
    }

    @Test
    @DisplayName("createTicket：缺描述或缺联系方式一律拒绝，且不打死网关")
    void createTicketValidation() {
        String noDescription = tool.createTicket("SO20261208001", " ", "13800001234", "NORMAL");
        verifyNoInteractions(gateway);
        assertTrue(noDescription.contains("问题描述"), noDescription);
        assertTrue(noDescription.contains("未建单"), noDescription);

        String noContact = tool.createTicket(null, "加湿器漏水", "", "NORMAL");
        assertTrue(noContact.contains("回访联系方式"), noContact);
        verifyNoInteractions(gateway);
    }

    @Test
    @DisplayName("createTicket：同会话同订单 30 分钟内幂等，网关只被调一次")
    void createTicketIdempotent() {
        when(gateway.createTicket(eq("1"), eq("SO20261208001"), anyString(), anyString(), anyString()))
                .thenReturn(new TicketResult("SY-20261214-0008", "待处理", "已提交，等待客服受理", LocalDateTime.now()));

        String first = tool.createTicket("SO20261208001", "加湿器漏水", "13800001234", "NORMAL");
        String second = tool.createTicket("SO20261208001", "加湿器漏水（又说了一遍）", "13800001234", "NORMAL");

        verify(gateway, times(1)).createTicket(anyString(), anyString(), anyString(), anyString(), anyString());
        assertTrue(first.contains("SY-20261214-0008"), first);
        assertTrue(second.contains("SY-20261214-0008"), second);
        assertTrue(second.contains("沿用原单号"), second);
    }

    @Test
    @DisplayName("createTicket：没有用户明确同意的对话证据时被护栏拦下，不调网关")
    void createTicketRequiresConsentEvidence() {
        when(consentGuard.allows(any())).thenReturn(false);
        String text = tool.createTicket("SO20261208001", "加湿器漏水", "13800001234", "NORMAL");
        verifyNoInteractions(gateway);
        assertTrue(text.contains("未建单"), text);
        assertTrue(text.contains("明确同意"), text);
        assertTrue(text.contains("复述"), text);
    }

    @Test
    @DisplayName("createTicket：URGENT 只标优先级、不谎称已受理，号码脱敏")
    void createTicketUrgent() {
        when(gateway.createTicket(anyString(), anyString(), anyString(), anyString(), anyString()))
                .thenReturn(new TicketResult("SY-20261214-0011", "待处理", "已提交，等待客服受理", LocalDateTime.now()));

        String text = tool.createTicket("SO20261208001", "漏水", "13800001234", "URGENT");
        verify(gateway).createTicket("1", "SO20261208001", "漏水", "13800001234", "URGENT");
        assertTrue(text.contains("已标记为人工处理"), text);
        assertFalse(text.contains("转接完成"), "不能声称已转接完成：" + text);
        assertTrue(text.contains("138****1234"), "联系方式要脱敏：" + text);
        assertFalse(text.contains("13800001234"), "完整号码不得出现在回复里：" + text);
    }

    @Test
    @DisplayName("queryTicket：他人工单被网关拒绝时回「工单不存在」，不泄露存在性")
    void queryTicketNotOwned() {
        when(gateway.queryTicket("1", "SY-20261213-0007"))
                .thenThrow(new BusinessException(BusinessFailure.NOT_FOUND, "工单"));

        String text = tool.queryTicket("SY-20261213-0007");
        assertTrue(text.contains("工单不存在"), text);
        assertTrue(text.contains("核对工单号"), text);
    }

    @Test
    @DisplayName("listMyTickets：只列本人候选；空列表给明确文案")
    void listMyTickets() {
        when(gateway.listTickets("1", 5)).thenReturn(List.of(
                new TicketSummary("SY-20261213-0007", "SO20261208001", "处理中", LocalDateTime.of(2026, 12, 13, 9, 30))));
        String text = tool.listMyTickets(null);
        assertTrue(text.contains("SY-20261213-0007"), text);
        assertTrue(text.contains("处理中"), text);
        assertTrue(text.contains("SO20261208001"), text);
        assertTrue(text.contains("确认"), text);

        when(gateway.listTickets("1", 5)).thenReturn(List.of());
        String empty = tool.listMyTickets(5);
        assertTrue(empty.contains("没有查到"), empty);
    }

    @Test
    @DisplayName("queryTicket：成功返回带处理进度，不编造")
    void queryTicketProgress() {
        when(gateway.queryTicket("1", "SY-20261213-0007")).thenReturn(
                new TicketResult("SY-20261213-0007", "处理中", "已受理 → 检测中", LocalDateTime.of(2026, 12, 13, 9, 30)));
        String text = tool.queryTicket("SY-20261213-0007");
        assertTrue(text.contains("处理中"), text);
        assertTrue(text.contains("处理进度"), text);
        assertTrue(text.contains("已受理 → 检测中"), text);
    }

    @Test
    @DisplayName("业务失败按四类语义单独计数（框架看不到这类失败）")
    void businessFailuresAreCounted() {
        when(gateway.getOrder("1", "SO404")).thenThrow(new BusinessException(BusinessFailure.TIMEOUT));
        when(gateway.getOrder("1", "SO403")).thenThrow(new BusinessException(BusinessFailure.FORBIDDEN));

        tool.getOrder("SO404");
        tool.getOrder("SO403");

        assertEquals(1.0, counter("timeout"), 1e-9, "超时要单独计数");
        assertEquals(1.0, counter("forbidden"), 1e-9, "无权限要单独计数");
        assertEquals(0.0, counter("not_found"), 1e-9, "没发生过的不该有计数");
    }

    private double counter(String type) {
        var counter = meterRegistry.find("tool_business_failures_total")
                .tag("tool", "getOrder").tag("type", type).counter();
        return counter == null ? 0.0 : counter.count();
    }

    @Test
    @DisplayName("联系方式脱敏：手机号、邮箱、短号各一种形态")
    void maskContact() {
        assertEquals("138****1234", BusinessTool.maskContact("13800001234"));
        assertEquals("a***@example.com", BusinessTool.maskContact("abc@example.com"));
        assertEquals("1***9", BusinessTool.maskContact("12339"));
        assertEquals("***", BusinessTool.maskContact(""));
    }

    private static OrderSummary summary() {
        return new OrderSummary("SO20261208001", "静音加湿器 4L", LocalDate.of(2026, 12, 8),
                new BigDecimal("199.00"), "已签收");
    }

    private static OrderDetail detail() {
        return new OrderDetail("SO20261208001", "静音加湿器 4L", "HUM-4L-WH", 1, new BigDecimal("199.00"),
                "已签收", LocalDateTime.of(2026, 12, 8, 10, 24), "顺丰 SF1234567890，12-10 已签收", 12);
    }

    private static ProductInfo product() {
        return new ProductInfo("静音加湿器 4L", "HUM-4L-WH", "4L 水箱 · 白色", "生活电器",
                new BigDecimal("199.00"), "有货", 12);
    }
}
