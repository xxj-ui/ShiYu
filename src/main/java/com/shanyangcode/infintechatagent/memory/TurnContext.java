package com.shanyangcode.infintechatagent.memory;

import com.shanyangcode.infintechatagent.memory.env.ClientEnv;
import lombok.Getter;

/**
 * 一次请求内的轮上下文：轮号、冻结版本号、消息缓冲与会话元数据。
 *
 * <p>为什么需要它：LangChain4j 的 {@code ChatMemory} 是按 memoryId 创建的，拿不到 HTTP 请求里的
 * 时区与 User-Agent，也不该由它去分配轮号。所以控制器在调用模型前先建好这份上下文，
 * 记忆实现和落库服务都从这里取。
 */
@Getter
public final class TurnContext {

    private final Long userId;
    private final Long sessionId;
    private final ClientEnv env;
    /** 轮开始时冻结的已完成轮数，作为缓存版本号 */
    private final int version;
    /** 本轮轮号，由 chat_session.next_turn_seq 原子分配 */
    private final int turnNo;
    private final TurnBuffer buffer;
    /** 本轮提问是否已落库（首次组装窗口前写一次） */
    private boolean userPersisted;
    /** 本轮已写入的档案卡条数，防止模型反复调用耗时 */
    private int profileWrites;
    /** 本轮提问落库后的消息 id，档案卡写入时作为来源 */
    private java.util.UUID userMessageId;
    /** 已完成轮的窗口，本轮内只算一次（版本号不变） */
    private java.util.List<com.shanyangcode.infintechatagent.memory.window.StoredMessage> window;

    public TurnContext(Long userId, Long sessionId, ClientEnv env, int version, int turnNo, long epochMillis) {
        this.userId = userId;
        this.sessionId = sessionId;
        this.env = env;
        this.version = version;
        this.turnNo = turnNo;
        this.buffer = new TurnBuffer(userId, sessionId, turnNo, epochMillis);
    }

    public String memoryId() {
        return userId + ":" + sessionId;
    }

    public void markUserPersisted() {
        this.userPersisted = true;
    }

    /** 本轮还能不能写档案卡（上限见 memory.profile.max-writes-per-turn） */
    public boolean canWriteProfile(int limit) {
        return profileWrites < limit;
    }

    public void incrementProfileWrites() {
        this.profileWrites++;
    }

    public void setUserMessageId(java.util.UUID userMessageId) {
        this.userMessageId = userMessageId;
    }

    /** 已完成轮的窗口；注意 LangChain4j 会缓存 ChatMemory 实例，所以窗口状态挂在轮上下文上而不是记忆对象上 */
    public java.util.List<com.shanyangcode.infintechatagent.memory.window.StoredMessage> window() {
        return window;
    }

    public void attachWindow(java.util.List<com.shanyangcode.infintechatagent.memory.window.StoredMessage> window) {
        this.window = window;
    }
}
