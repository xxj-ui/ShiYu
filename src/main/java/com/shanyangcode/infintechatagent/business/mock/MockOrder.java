package com.shanyangcode.infintechatagent.business.mock;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * data/mock/orders.json 的一条记录。比 OrderDetail 多一个 userId：
 * 它就是查询作用域，只在 mock 包内使用，不对外返回。
 */
public record MockOrder(
        String userId,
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
