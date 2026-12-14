package com.shanyangcode.infintechatagent.memory.window;

/**
 * 从 chat_message 读出的一条消息。
 *
 * <p>刻意不依赖 LangChain4j 的 {@code ChatMessage}：窗口组装是纯函数，单测不需要构造框架对象，
 * 也不该因为框架升级而改测试。
 *
 * <p>{@code hasToolCalls} 决定带工具调用的 ai 行是否进入窗口 —— 按设计只落库、不回放：
 * OpenAI 兼容协议要求 {@code role=tool} 紧跟带 tool_calls 的 assistant 且 tool_call_id 匹配，
 * 而库里只存了请求结构、无法保证与 tool 行一一配对，回放会直接 400。
 */
public record StoredMessage(long seq, String role, String content, boolean hasToolCalls) {

    public static final String ROLE_USER = "user";
    public static final String ROLE_AI = "ai";
    public static final String ROLE_TOOL = "tool";

    /**
     * 显式标注规范化构造器：本 record 另有一个三参便捷构造器，
     * Jackson 在多构造器下无法自动选定，反序列化会直接失败（缓存永远读不回来）。
     */
    @com.fasterxml.jackson.annotation.JsonCreator
    public StoredMessage(@com.fasterxml.jackson.annotation.JsonProperty("seq") long seq,
                         @com.fasterxml.jackson.annotation.JsonProperty("role") String role,
                         @com.fasterxml.jackson.annotation.JsonProperty("content") String content,
                         @com.fasterxml.jackson.annotation.JsonProperty("hasToolCalls") boolean hasToolCalls) {
        this.seq = seq;
        this.role = role;
        this.content = content;
        this.hasToolCalls = hasToolCalls;
    }

    public StoredMessage(long seq, String role, String content) {
        this(seq, role, content, false);
    }

    @com.fasterxml.jackson.annotation.JsonIgnore
    public boolean isUser() {
        return ROLE_USER.equals(role);
    }

    @com.fasterxml.jackson.annotation.JsonIgnore
    public boolean isAi() {
        return ROLE_AI.equals(role);
    }

    @com.fasterxml.jackson.annotation.JsonIgnore
    public boolean isTool() {
        return ROLE_TOOL.equals(role);
    }

    /** 可进窗口的 ai 行：纯文本回答 */
    @com.fasterxml.jackson.annotation.JsonIgnore
    public boolean isReplayableAi() {
        return isAi() && !hasToolCalls;
    }

    public int utf8Bytes() {
        return content == null ? 0 : content.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
    }
}
