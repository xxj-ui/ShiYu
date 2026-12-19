package com.shanyangcode.infintechatagent.business.mock;

import com.shanyangcode.infintechatagent.business.BusinessException;
import com.shanyangcode.infintechatagent.business.BusinessFailure;
import com.shanyangcode.infintechatagent.business.model.OrderDetail;
import com.shanyangcode.infintechatagent.business.model.OrderSummary;
import com.shanyangcode.infintechatagent.business.model.ProductInfo;
import com.shanyangcode.infintechatagent.business.model.TicketResult;
import com.shanyangcode.infintechatagent.business.model.TicketSummary;
import com.shanyangcode.infintechatagent.config.BusinessProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 演示网关的行为单测：作用域、时间窗、字段白名单、建单幂等、四类失败。
 *
 * <p>对应 openspec: add-business-tools 第 1 组，验收口径见 docs/design/客服模块设计.md §11.7。
 * 只证明"链路通、语义对"，不证明真实上游数据正确。
 */
class MockBusinessGatewayTest {

    private static final String ME = "1";
    private static final String OTHER = "2";

    private MockBusinessGateway gateway;

    @BeforeEach
    void setUp() {
        BusinessProperties properties = new BusinessProperties();
        properties.getMock().setDataPath("./data/mock");
        gateway = new MockBusinessGateway(new MockDataStore(properties));
    }

    @Test
    @DisplayName("订单详情：越权与不存在一律回「查不到」，不泄露存在性")
    void getOrder() {
        OrderDetail detail = gateway.getOrder(ME, "SO20261208001");
        assertEquals("静音加湿器 4L", detail.productName());
        assertEquals(12, detail.warrantyMonths());
        assertTrue(detail.logisticsSummary().contains("SF"), "详情带物流摘要");

        assertEquals(BusinessFailure.NOT_FOUND, failureOf(() -> gateway.getOrder(ME, "SO20261209004")),
                "别人的订单按查不到处理");
        assertEquals(BusinessFailure.NOT_FOUND, failureOf(() -> gateway.getOrder(ME, "SO000000000")));
    }

    @Test
    @DisplayName("商品查询：名称与型号都能命中，可加类目过滤，无命中回查不到")
    void queryProduct() {
        List<ProductInfo> byName = gateway.queryProduct("加湿器", null);
        assertEquals(1, byName.size());
        assertEquals(new BigDecimal("199.00"), byName.get(0).price(), "价格保留两位小数");
        assertEquals(1, gateway.queryProduct("TB-310", null).size(), "按信号也能命中");
        assertEquals(1, gateway.queryProduct("锅", "厨房电器").size(), "类目过滤生效");
        assertEquals(4, gateway.queryProduct("", null).size(), "空关键词列出全部在售商品");
        assertEquals(BusinessFailure.NOT_FOUND, failureOf(() -> gateway.queryProduct("电饭煲", null)));
    }

    @Test
    @DisplayName("建单：30 分钟内同单幂等，单号不撞已有工单并递增")
    void createTicket() {
        TicketResult first = gateway.createTicket(ME, "SO20261208001", "加湿器漏水", "13800001234", "URGENT");
        assertEquals("待处理", first.status());
        assertTrue(first.ticketNo().startsWith("SY-"));

        TicketResult again = gateway.createTicket(ME, "SO20261208001", "重复提交", "13800001234", "URGENT");
        assertEquals(first.ticketNo(), again.ticketNo(), "同会话同订单 30 分钟内应复用已有工单");

        TicketResult other = gateway.createTicket(ME, "SO20261205002", "牙刷不充电", "13800001234", "NORMAL");
        assertFalse(other.ticketNo().equals("SY-20261213-0007"), "不得与演示数据里已有的工单撞号");
        assertTrue(other.ticketNo().compareTo(first.ticketNo()) > 0, "单号序号递增");

        assertEquals(BusinessFailure.NOT_FOUND,
                failureOf(() -> gateway.createTicket(ME, "SO20261209004", "破了个洞", "13800001234", "NORMAL")),
                "关联他人订单时拦在建单前");
    }

    @Test
    @DisplayName("查单：能查到演示数据里的工单，查他人的回查不到")
    void queryTicket() {
        TicketResult ticket = gateway.queryTicket(ME, "SY-20261213-0007");
        assertEquals("处理中", ticket.status());
        assertTrue(ticket.progress() != null && !ticket.progress().isBlank(), "应返回处理进度");

        assertEquals(BusinessFailure.NOT_FOUND, failureOf(() -> gateway.queryTicket(OTHER, "SY-20261213-0007")));
    }

    @Test
    @DisplayName("工单列表：只回本人、按更新时间倒序、受条数上限约束")
    void listTickets() {
        TicketResult created = gateway.createTicket(ME, "SO20261208001", "加湿器漏水", "13800001234", "NORMAL");
        List<TicketSummary> mine = gateway.listTickets(ME, 5);
        assertTrue(mine.size() >= 2, "应包含演示工单与新建工单");
        assertEquals(created.ticketNo(), mine.get(0).ticketNo(), "按更新时间倒序，新建的排最前");
        assertTrue(gateway.listTickets(OTHER, 5).isEmpty(), "没有工单返回空列表，不泄露他人工单");
        assertTrue(gateway.listTickets(ME, 1).size() <= 1, "条数上限生效");
    }

    @Test
    @DisplayName("四类失败可模拟，且文案各不相同")
    void simulatedFailures() {
        BusinessException timeout = assertThrows(BusinessException.class, () -> gateway.getOrder(ME, "SO-TIMEOUT"));
        BusinessException forbidden = assertThrows(BusinessException.class, () -> gateway.getOrder(ME, "SO-FORBIDDEN"));
        BusinessException upstream = assertThrows(BusinessException.class, () -> gateway.getOrder(ME, "SO-ERROR"));

        assertEquals("查询超时，可稍后重试", timeout.userFacingMessage());
        assertEquals("无权限访问该类信息", forbidden.userFacingMessage());
        assertEquals("服务暂不可用", upstream.userFacingMessage());
        assertEquals(3, List.of(timeout, forbidden, upstream).stream()
                .map(BusinessException::userFacingMessage).distinct().count(),
                "三类失败文案必须可区分，模型据此决定下一步");
    }

    @Test
    @DisplayName("返回类型的字段严格等于白名单")
    void fieldWhitelist() {
        assertEquals(List.of("orderId", "productName", "orderedAt", "paidAmount", "orderStatus"),
                components(OrderSummary.class));
        assertEquals(List.of("orderId", "productName", "productModel", "quantity", "paidAmount",
                        "orderStatus", "orderedAt", "logisticsSummary", "warrantyMonths"),
                components(OrderDetail.class));
        assertEquals(List.of("productName", "model", "spec", "category", "price", "stockStatus", "warrantyMonths"),
                components(ProductInfo.class));
        assertEquals(List.of("ticketNo", "status", "progress", "updatedAt"), components(TicketResult.class));
        assertEquals(List.of("ticketNo", "orderId", "status", "updatedAt"), components(TicketSummary.class));
    }

    private static List<String> components(Class<? extends Record> type) {
        return Arrays.stream(type.getRecordComponents()).map(RecordComponent::getName).toList();
    }

    private static BusinessFailure failureOf(Runnable action) {
        return assertThrows(BusinessException.class, action::run).failure();
    }
}
