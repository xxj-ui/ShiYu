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
    /** 本轮激活的技能名（识别候选对应的 skill）；只在内存中存在，不进历史窗口 */
    private java.util.Set<String> activeSkills = java.util.Set.of();
    /** 识别失败 / unknown / 关闭识别时给全量工具（现状行为） */
    private boolean toolFallback;
    /** 本轮走的路由：faq / clarify / recognition / fallback */
    private String route;
    /** 识别出的候选 id */
    private String intent;
    /** 识别出的用户情绪（Emotion 枚举名） */
    private String emotion;
    /** 愤怒标记：系统提示词追加安抚与建单优先级提示 */
    private boolean urgent;
    /** 轮开始的毫秒时间戳（与 TurnBuffer 的 seq 基准同一时刻），轮末算耗费用 */
    private final long startedAtMillis;
    /** 本轮实际执行过的工具调用（名 / 成败 / 耗时），按执行顺序；轮末落库与报指标用 */
    private final java.util.List<ToolObservation> toolObservations = new java.util.concurrent.CopyOnWriteArrayList<>();
    /** 本轮工具返回过的工单号（输出护栏只放行这些号码，防止编造） */
    private final java.util.Set<String> allowedTicketNos = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** 本轮链路的父 span（轮开始时的当前 span）；跨线程埋点（工具、模型回调）拿它当父节点 */
    private io.micrometer.tracing.Span traceParent;

    public void setTraceParent(io.micrometer.tracing.Span traceParent) {
        this.traceParent = traceParent;
    }

    /** 一次工具调用的观测记录 */
    public record ToolObservation(String name, boolean ok, long durationMs) {
    }

    public TurnContext(Long userId, Long sessionId, ClientEnv env, int version, int turnNo, long epochMillis) {
        this.userId = userId;
        this.sessionId = sessionId;
        this.env = env;
        this.version = version;
        this.turnNo = turnNo;
        this.startedAtMillis = epochMillis;
        this.buffer = new TurnBuffer(userId, sessionId, turnNo, epochMillis);
    }

    /** 登记本轮工具返回过的工单号（createTicket / queryTicket / listMyTickets） */
    public void recordTicketNo(String ticketNo) {
        if (ticketNo != null && !ticketNo.isBlank()) {
            allowedTicketNos.add(ticketNo.trim());
        }
    }

    public java.util.Set<String> getAllowedTicketNos() {
        return java.util.Set.copyOf(allowedTicketNos);
    }

    /** 本轮是否成功调用过某个工具（输出护栏核对"已受理"声明是否真实） */
    public boolean hasSuccessfulTool(String name) {
        return toolObservations.stream().anyMatch(o -> o.name().equals(name) && o.ok());
    }

    public void recordToolCall(String name, boolean ok, long durationMs) {
        if (name != null) {
            toolObservations.add(new ToolObservation(name, ok, Math.max(0, durationMs)));
        }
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

    public void setActiveSkills(java.util.Set<String> activeSkills) {
        this.activeSkills = activeSkills == null || activeSkills.isEmpty()
                ? java.util.Set.of()
                : java.util.Collections.unmodifiableSet(new java.util.LinkedHashSet<>(activeSkills));
    }

    public void setToolFallback(boolean toolFallback) {
        this.toolFallback = toolFallback;
    }

    public void setRoute(String route) {
        this.route = route;
    }

    public void setIntent(String intent) {
        this.intent = intent;
    }

    public void setEmotion(String emotion) {
        this.emotion = emotion;
    }

    public void setUrgent(boolean urgent) {
        this.urgent = urgent;
    }
}
