package com.shanyangcode.infintechatagent.business.mock;

import java.time.LocalDateTime;

/**
 * data/mock/tickets.json 的一条记录，同样带 userId 作为作用域。
 */
public record MockTicket(
        String userId,
        String ticketNo,
        String orderId,
        String description,
        String contact,
        String status,
        String priority,
        String progress,
        LocalDateTime updatedAt) {
}
