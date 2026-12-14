package com.shanyangcode.infintechatagent.persist.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * 用户档案卡：一行一个 {@code kind}，同用户下 {@code kind} 唯一。
 *
 * <p>为什么是行式表而不是一条 JSONB：归并、覆盖、按 {@code updated_at} 淘汰都按 kind 定位，
 * 行式可以直接用 {@code ON CONFLICT (user_id, kind) DO UPDATE} 一条语句完成覆盖并 revision+1；
 * 一条 JSONB 要读—改—写，并发下会丢更新。
 */
@Data
@TableName("user_profile")
public class UserProfileEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    /** 归并后的规范名，白名单见 {@code memory.profile.kind-whitelist} */
    private String kind;

    private String content;

    /** 覆盖次数，从 1 开始 */
    private Integer revision;

    /** 写入依据的用户消息，便于回溯"这句话是哪轮说的" */
    private UUID sourceMessageId;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;
}
