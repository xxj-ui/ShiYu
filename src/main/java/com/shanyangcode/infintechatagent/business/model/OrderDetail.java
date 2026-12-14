package com.shanyangcode.infintechatagent.business.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 订单详情：在摘要之外补型号、数量、物流摘要与保修月数，仍不含收货地址与支付方式。
 */
public record OrderDetail(
        String orderId,
        String productName,
        String productModel,
        int quantity,
        BigDecimal paidAmount,
        String orderStatus,
        LocalDateTime orderedAt,
        String logisticsSummary,
        int warrantyMonths) {
}
