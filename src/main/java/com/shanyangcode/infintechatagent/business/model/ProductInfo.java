package com.shanyangcode.infintechatagent.business.model;

import java.math.BigDecimal;

/**
 * 商品信息，字段白名单：名称、型号、规格、类目、价格、库存状态、保修月数。
 *
 * <p>价格与库存只信本工具返回：知识库语料里不写具体价格（双源冲突规则）。
 */
public record ProductInfo(
        String productName,
        String model,
        String spec,
        String category,
        BigDecimal price,
        String stockStatus,
        int warrantyMonths) {
}
