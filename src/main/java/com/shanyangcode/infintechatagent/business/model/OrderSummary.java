package com.shanyangcode.infintechatagent.business.model;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 订单摘要，字段白名单：订单号、商品名称、下单日期、实付金额、订单状态。
 *
 * <p>不含收货地址、支付方式、完整手机号——与"识别是哪一单"无关的字段一律不返回。
 */
public record OrderSummary(
        String orderId,
        String productName,
        LocalDate orderedAt,
        BigDecimal paidAmount,
        String orderStatus) {
}
