package com.shanyangcode.infintechatagent.persist.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * 消息明细表，一条消息一行，只 INSERT 不 UPDATE。
 *
 * <p>类名带 Entity 后缀是为了避开 LangChain4j 的 {@code dev.langchain4j.data.message.ChatMessage}——
 * 本类与它会在 {@code CompressibleChatMemory} 里同时出现，同名会逼着写全限定名。
 *
 * <p>主键必须是 {@link IdType#INPUT}：{@code message_id} 是 uuid，由应用在投递前生成，
 * 既当幂等键又当与 Redis 的对应关系。MP 默认的 {@code ASSIGN_ID} 会生成雪花 Long，
 * 往 uuid 列插数字直接类型错误；{@code ASSIGN_UUID} 也不行，那样幂等键就不归应用掌控了。
 */
@Data
@TableName("chat_message")
public class ChatMessageEntity {

    @TableId(type = IdType.INPUT)
    private UUID messageId;

    private Long userId;

    private Long sessionId;

    /** 排序键：epochMilli * 1000 + 列表下标，只用于排序，不承担唯一性 */
    /** 轮号：同一轮的问答共享同一个值，摘要的要点用它指回轮次 */
    private Integer turnNo;

    private Long seq;

    /** user / ai / tool */
    private String role;

    private String content;

    private Integer tokenCount;

    /** 工具调用请求（id / name / arguments），只落库供审计与回放，不进窗口 */
    private String toolCalls;

    /** DDL 默认值 now() 维护，实体不主动赋值 */
    /** created_at 是 timestamptz，必须用 OffsetDateTime 读，理由见 ChatSessionEntity */
    private OffsetDateTime createdAt;
}
