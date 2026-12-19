package com.shanyangcode.infintechatagent.business.model;

import java.time.LocalDateTime;

/**
 * 工单摘要（列表用）：工单号、关联订单号、状态、更新时间。
 *
 * <p>用户没记工单号时先用它列出候选，确认后再按需查详情。
 */
public record TicketSummary(
        String ticketNo,
        String orderId,
        String status,
        LocalDateTime updatedAt) {
}
