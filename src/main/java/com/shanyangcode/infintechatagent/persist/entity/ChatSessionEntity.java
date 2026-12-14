package com.shanyangcode.infintechatagent.persist.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.OffsetDateTime;

/**
 * 会话汇总表。每次落库消息时 upsert，供"列出用户会话"使用。
 *
 * <p>主键是 bigserial，所以用 {@link IdType#AUTO} 交给数据库。
 * 若误用 {@code ASSIGN_ID}（雪花 Long），会与自增序列打架。
 */
@Data
@TableName("chat_session")
public class ChatSessionEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    private Long sessionId;

    /**
     * DDL 默认值 now() 维护，实体不主动赋值。
     *
     * <p>用 {@link OffsetDateTime} 而不是 {@code LocalDateTime}：列是 {@code timestamptz}，
     * pgjdbc 42.7 起拒绝把 TIMESTAMPTZ 读成 LocalDateTime
     * （Cannot convert the column of type TIMESTAMPTZ to requested type java.time.LocalDateTime）。
     */
    private OffsetDateTime firstSeenAt;

    private OffsetDateTime lastActiveAt;

    private Integer messageCount;

    /** 压缩后的摘要，跨 Redis TTL 长期保留；原文另存 chat_message */
    private String summary;

    /** 摘要已覆盖到的轮次；用于幂等与增量整合的边界 */
    private Integer summaryUpdatedTurn;

    /** PENDING / RUNNING / READY / FAILED */
    private String summaryStatus;

    /** 摘要被覆盖重写的次数 */
    private Integer summaryRevision;

    private OffsetDateTime summaryUpdatedAt;

    /** 连续失败次数，达到上限后不再自动重试 */
    private Integer summaryAttempts;
}
