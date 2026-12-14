package com.shanyangcode.infintechatagent.memory;

import com.shanyangcode.infintechatagent.persist.dto.ChatMessageEvent;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * 一轮对话的写入缓冲。
 *
 * <p>落库粒度是"轮"，不是"每条消息"：轮开始写 user 一行并拿到轮号，轮末一个事务写 ai 与 tool 行。
 * 好处是失败/取消的轮不会留下半截数据，事务数也从 4~5 次降到 2 次。
 *
 * <p>序号规则：{@code seq = epochMillis * 1000 + 轮内下标}（下标从 1 开始）。不依赖共享列表长度，
 * 所以不需要原来的 Redis 分布式锁；唯一性仍由 {@code message_id} 主键保证。
 *
 * <p>纯内存对象，不碰数据库、不碰 Redis，可以直接单测。
 */
public final class TurnBuffer {

    /** 只请求工具、还没产出文本的 ai 消息，用占位符保证 user/ai 成对 */
    public static final String TOOL_CALL_PLACEHOLDER = "[tool_calls]";

    private final Long userId;
    private final Long sessionId;
    private final Integer turnNo;
    private final long baseSeq;
    private final Supplier<UUID> idSupplier;
    private final List<ChatMessage> messages = new ArrayList<>();

    public TurnBuffer(Long userId, Long sessionId, Integer turnNo, long epochMillis) {
        this(userId, sessionId, turnNo, epochMillis, UUID::randomUUID);
    }

    TurnBuffer(Long userId, Long sessionId, Integer turnNo, long epochMillis, Supplier<UUID> idSupplier) {
        this.userId = userId;
        this.sessionId = sessionId;
        this.turnNo = turnNo;
        this.baseSeq = epochMillis * 1000L;
        this.idSupplier = idSupplier;
    }

    public void add(ChatMessage message) {
        if (message != null) {
            messages.add(message);
        }
    }

    public List<ChatMessage> messages() {
        return List.copyOf(messages);
    }

    public int size() {
        return messages.size();
    }

    public long seqAt(int indexFromZero) {
        return baseSeq + indexFromZero + 1;
    }

    /**
     * 轮开始时要落库的那条：本轮的用户提问。
     *
     * <p>不假设提问一定在缓冲下标 0 —— 框架可能先把 SystemMessage 之类放进内存，
     * 所以按"第一条 UserMessage"定位；找不到说明调用方用错了缓冲，直接抛出而不是静默丢数据。
     */
    public ChatMessageEvent startEvent() {
        int index = indexOfFirstUser();
        if (index < 0) {
            throw new IllegalStateException("轮开始时缓冲里没有 UserMessage");
        }
        return toEvent(index, messages.get(index));
    }

    /**
     * 轮末 flush：返回 ai 与 tool 行（提问已在轮开始落过，SystemMessage 不入库）。
     * 失败/取消的轮不要调用本方法 —— 那样库里就不会出现"有提问没回答"的半截轮。
     */
    public List<ChatMessageEvent> flushEvents() {
        int userIndex = indexOfFirstUser();
        List<ChatMessageEvent> events = new ArrayList<>();
        for (int i = 0; i < messages.size(); i++) {
            if (i == userIndex) {
                continue;
            }
            ChatMessageEvent event = toEvent(i, messages.get(i));
            if (event != null) {
                events.add(event);
            }
        }
        return events;
    }

    private int indexOfFirstUser() {
        for (int i = 0; i < messages.size(); i++) {
            if (messages.get(i) instanceof UserMessage) {
                return i;
            }
        }
        return -1;
    }

    /**
     * 本轮可回放进窗口的消息（user 文本 + 纯文本 ai），带上与落库一致的轮内序号。
     * tool 行与带工具调用的 ai 行不在这里 —— 它们只存不回放。
     */
    public List<com.shanyangcode.infintechatagent.memory.window.StoredMessage> replayableMessages() {
        List<com.shanyangcode.infintechatagent.memory.window.StoredMessage> out = new ArrayList<>();
        for (int i = 0; i < messages.size(); i++) {
            ChatMessage message = messages.get(i);
            if (message instanceof UserMessage userMessage) {
                out.add(new com.shanyangcode.infintechatagent.memory.window.StoredMessage(
                        seqAt(i), com.shanyangcode.infintechatagent.memory.window.StoredMessage.ROLE_USER,
                        userMessage.singleText(), false));
            } else if (message instanceof AiMessage aiMessage
                    && !aiMessage.hasToolExecutionRequests()
                    && aiMessage.text() != null) {
                out.add(new com.shanyangcode.infintechatagent.memory.window.StoredMessage(
                        seqAt(i), com.shanyangcode.infintechatagent.memory.window.StoredMessage.ROLE_AI,
                        aiMessage.text(), false));
            }
        }
        return out;
    }

    /** SystemMessage 不入库（每轮都一样，纯冗余），返回 null 由调用方跳过 */
    private ChatMessageEvent toEvent(int index, ChatMessage message) {
        String role;
        String content;
        String toolCalls = null;

        if (message instanceof UserMessage userMessage) {
            role = "user";
            content = userMessage.singleText();
        } else if (message instanceof AiMessage aiMessage) {
            role = "ai";
            content = aiMessage.text() != null ? aiMessage.text() : TOOL_CALL_PLACEHOLDER;
            toolCalls = ToolCallsCodec.encode(aiMessage.toolExecutionRequests());
        } else if (message instanceof ToolExecutionResultMessage toolMessage) {
            role = "tool";
            content = toolMessage.text();
        } else if (message instanceof SystemMessage) {
            return null;
        } else {
            return null;
        }

        return new ChatMessageEvent(idSupplier.get(), userId, sessionId, turnNo, seqAt(index), role,
                content != null ? content : "", null, toolCalls);
    }
}
