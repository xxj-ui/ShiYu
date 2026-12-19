package com.shanyangcode.infintechatagent.business.model;

import java.time.LocalDateTime;

/**
 * 工单结果：工单号、状态、处理进度、更新时间。
 *
 * <p>工单号由上游生成，本模块不自行编号；对外只能逐字引用这里的返回值。
 */
public record TicketResult(
        String ticketNo,
        String status,
        String progress,
        LocalDateTime updatedAt) {
}
