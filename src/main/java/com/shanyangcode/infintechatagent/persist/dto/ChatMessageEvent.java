package com.shanyangcode.infintechatagent.persist.dto;

import java.util.UUID;

/**
 * 落库载荷。与 {@code ChatMessageEntity} 分开，是为了让写入路径只带必要的字段，
 * 也方便后续阶段二接 Redis Stream 时直接序列化成消息体。
 *
 * @param turnNo    轮号；摘要的要点要能指回具体轮次
 * @param toolCalls 工具调用请求的 JSON（{@code [{"id","name","arguments"}]}），无工具调用时为 null
 */
public record ChatMessageEvent(
        UUID messageId,
        Long userId,
        Long sessionId,
        Integer turnNo,
        long seq,
        String role,
        String content,
        Integer tokenCount,
        String toolCalls
) {

    /** 兼容旧调用点：不带轮号、带工具调用 */
    public ChatMessageEvent(UUID messageId, Long userId, Long sessionId, long seq,
                            String role, String content, Integer tokenCount, String toolCalls) {
        this(messageId, userId, sessionId, null, seq, role, content, tokenCount, toolCalls);
    }

    /** 兼容旧调用点：不带轮号、不带工具调用 */
    public ChatMessageEvent(UUID messageId, Long userId, Long sessionId, long seq,
                            String role, String content, Integer tokenCount) {
        this(messageId, userId, sessionId, null, seq, role, content, tokenCount, null);
    }
}
