package com.shanyangcode.infintechatagent.persist.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shanyangcode.infintechatagent.Monitor.AgentTracing;
import com.shanyangcode.infintechatagent.config.ChatMemoryConfig;
import com.shanyangcode.infintechatagent.Monitor.TurnMetricsCollector;
import com.shanyangcode.infintechatagent.memory.TurnContext;
import com.shanyangcode.infintechatagent.memory.env.ClientEnv;
import com.shanyangcode.infintechatagent.memory.env.ClientEnvParser;
import com.shanyangcode.infintechatagent.memory.window.StoredMessage;
import com.shanyangcode.infintechatagent.memory.window.WindowAssembler;
import com.shanyangcode.infintechatagent.memory.window.WindowParams;
import com.shanyangcode.infintechatagent.memory.window.WindowResult;
import com.shanyangcode.infintechatagent.memory.window.WindowSnapshotCache;
import com.shanyangcode.infintechatagent.model.dto.ChatRequest;
import com.shanyangcode.infintechatagent.persist.dto.ChatMessageEvent;
import com.shanyangcode.infintechatagent.persist.dto.TurnStart;
import com.shanyangcode.infintechatagent.persist.mapper.ChatSessionMapper;
import io.micrometer.tracing.Span;
import com.shanyangcode.infintechatagent.persist.mapper.ChatTurnMetricMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 轮的开始与结束：分配轮号、落提问、轮末统一落库并推进版本。
 *
 * <p>对应 openspec 的两条行为：提问在调用模型前入库；成功轮在结束处统一提交。
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ChatTurnService {

    private final ChatSessionMapper chatSessionMapper;
    private final ChatMessagePersistService chatMessagePersistService;
    private final WindowSnapshotCache snapshotCache;
    private final ChatMemoryConfig memoryConfig;
    private final ObjectMapper objectMapper;
    private final ChatTurnMetricMapper turnMetricMapper;
    private final TurnMetricsCollector turnMetricsCollector;

    /** 轮开始：确保会话行存在、原子分配轮号、冻结版本号 */
    public TurnContext begin(ChatRequest request, String userAgent, String acceptLanguage) {
        Long userId = request.getUserId();
        Long sessionId = request.getSessionId();
        if (userId == null || sessionId == null) {
            throw new IllegalArgumentException("userId 与 sessionId 不能为空");
        }

        ClientEnv env = ClientEnvParser.parse(userAgent, acceptLanguage, request.getTimezone());
        if (env.usesDefaultTimezone()) {
            log.debug("请求未带 timezone，按 {} 处理 session={}", env.timezone(), sessionId);
        }

        Span outer = AgentTracing.current();
        return AgentTracing.traced("turn.begin", outer, span -> {
            chatSessionMapper.ensureSession(userId, sessionId);
            TurnStart start = chatSessionMapper.beginTurn(userId, sessionId,
                    env.timezone(), env.uiLang(), toJson(env));
            if (start == null || start.getVersion() == null || start.getTurnNo() == null) {
                throw new IllegalStateException("分配轮号失败: session=" + sessionId);
            }

            TurnContext context = new TurnContext(userId, sessionId, env,
                    start.getVersion(), start.getTurnNo(), System.currentTimeMillis());
            // 本轮后续的模型 / 工具 / 收尾 span 都挂到外层 span（HTTP 入口）上，跨线程也能接回同一棵 trace
            context.setTraceParent(outer != null ? outer : span);
            // Langfuse 要按会话/用户过滤：根 span 与本轮所有 span 都带这两个属性
            AgentTracing.tagIdentity(outer, sessionId, userId);
            AgentTracing.tagIdentity(span, sessionId, userId);
            span.tag("turn_no", String.valueOf(start.getTurnNo()))
                    .tag("version", String.valueOf(start.getVersion()));
            log.info("turn begin session={} turn={} version={} tz={} lang={} client={}",
                    sessionId, start.getTurnNo(), start.getVersion(),
                    env.timezone(), env.uiLang(), env.os() + "/" + env.browser());
            return context;
        });
    }

    /** 首次组装窗口前把本轮提问落库（幂等由 message_id 主键保证） */
    public void persistUser(TurnContext context) {
        if (context.getBuffer().size() == 0) {
            return;
        }
        ChatMessageEvent event = context.getBuffer().startEvent();
        // 记下消息 id：档案卡写入时要用它作为 source_message_id
        context.setUserMessageId(event.messageId());
        chatMessagePersistService.persist(event);
    }

    /**
     * 轮末：一个事务写入 ai 与 tool 行，推进 completed_turn，再覆盖写窗口快照。
     * 失败/取消的轮不要调用本方法 —— 提问行留着，但不进历史窗口。
     */
    @Transactional
    public void finish(TurnContext context) {
        AgentTracing.tracedRun("memory.turn.finish", context.getTraceParent(), span -> {
            tagTurn(span, context, "ok");
            List<ChatMessageEvent> events = context.getBuffer().flushEvents();
            chatMessagePersistService.persistAll(events);
            int updated = chatSessionMapper.completeTurn(context.getUserId(), context.getSessionId(), context.getTurnNo());

            try {
                writeSnapshot(context);
            } catch (Exception e) {
                log.warn("窗口快照写入失败（不影响本轮结果）session={}: {}", context.getSessionId(), e.getMessage());
            }

            span.tag("events", String.valueOf(events.size()));
            log.info("turn finish session={} turn={} events={} completedTurnUpdated={}",
                    context.getSessionId(), context.getTurnNo(), events.size(), updated);
            recordObservation(context, "ok", null);
        });
    }

    /** 轮收尾 span 的公共标签：路由 / 意图 / 情绪 / 技能 / 工具清单 */
    private static void tagTurn(Span span, TurnContext context, String status) {
        AgentTracing.tagIdentity(span, context.getSessionId(), context.getUserId());
        span.tag("status", status)
                .tag("route", String.valueOf(context.getRoute()))
                .tag("intent", String.valueOf(context.getIntent()))
                .tag("emotion", String.valueOf(context.getEmotion()));
        if (!context.getActiveSkills().isEmpty()) {
            span.tag("skills", String.join(",", context.getActiveSkills()));
        }
        List<TurnContext.ToolObservation> tools = context.getToolObservations();
        span.tag("tool_count", String.valueOf(tools.size()));
        if (!tools.isEmpty()) {
            span.tag("tools", tools.stream().map(TurnContext.ToolObservation::name)
                    .collect(java.util.stream.Collectors.joining(",")));
        }
    }

    /** 失败/取消的轮也留一条观测记录（耗时 + 已发生的工具调用 + 原因），便于排查 */
    public void recordAbandoned(TurnContext context, String reason) {
        AgentTracing.tracedRun("memory.turn.finish", context.getTraceParent(), span -> {
            tagTurn(span, context, "abandoned");
            span.tag("note", truncate(reason, 120));
            recordObservation(context, "abandoned", reason);
        });
    }

    /**
     * 轮次观测落库 + 报指标：耗时、路由/意图/情绪/技能、本轮实际调用的工具（名/成败/耗时）。
     * 观测是旁路，写失败只记日志，不影响本轮结果。
     */
    private void recordObservation(TurnContext context, String status, String note) {
        long durationMs = Math.max(0, System.currentTimeMillis() - context.getStartedAtMillis());
        List<TurnContext.ToolObservation> tools = context.getToolObservations();

        turnMetricsCollector.recordTurn(context.getRoute(), status, durationMs, tools.size());

        try {
            String skills = context.getActiveSkills().isEmpty() ? null : String.join(",", context.getActiveSkills());
            turnMetricMapper.insertMetric(context.getUserId(), context.getSessionId(), context.getTurnNo(), status,
                    context.getRoute(), context.getIntent(), context.getEmotion(), skills,
                    (int) Math.min(durationMs, Integer.MAX_VALUE), tools.size(),
                    objectMapper.writeValueAsString(tools), truncate(note, 200));
        } catch (Exception e) {
            log.warn("轮次观测落库失败（不影响本轮结果）session={} turn={}: {}",
                    context.getSessionId(), context.getTurnNo(), e.getMessage());
        }
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }

    /** 快照内容 = 已完成轮的窗口 + 本轮可回放消息，再按参数裁剪一次 */
    private void writeSnapshot(TurnContext context) {
        AgentTracing.tracedRun("memory.snapshot.put", context.getTraceParent(), span -> {
            AgentTracing.tagIdentity(span, context.getSessionId(), context.getUserId());
            span.tag("version", String.valueOf(context.getVersion()));
            writeSnapshotInner(context);
        });
    }

    private void writeSnapshotInner(TurnContext context) {
        if (context.window() == null) {
            // 本轮没走过窗口组装（如 FAQ 直答 / 澄清短路：没有调 AiServices，也就没触发 WindowChatMemory）。
            // 此时只能看到本轮缓冲，写快照会把历史窗口截成只有这一轮；直接跳过——
            // 旧快照版本号更小，下一轮按版本校验会回源 DB 重新组装，历史不丢。
            log.debug("本轮未组装窗口，跳过快照写入 session={} turn={}",
                    context.getSessionId(), context.getTurnNo());
            return;
        }
        List<StoredMessage> all = new java.util.ArrayList<>(context.window());
        all.addAll(context.getBuffer().replayableMessages());

        WindowAssembler assembler = new WindowAssembler(windowParams());
        WindowResult result = assembler.assemble(all);

        String key = WindowSnapshotCache.key(context.getUserId(), context.getSessionId());
        snapshotCache.put(key, context.getTurnNo(), windowParams().fingerprint(),
                result.messages(), snapshotCache.ttlSeconds());
    }

    public WindowParams windowParams() {
        ChatMemoryConfig.Window window = memoryConfig.getWindow();
        return new WindowParams(window.getMaxBytes(), window.getMaxTurns(), window.getMinTurns());
    }

    private String toJson(ClientEnv env) {
        try {
            return objectMapper.writeValueAsString(env);
        } catch (Exception e) {
            log.warn("客户端环境序列化失败，按空对象落库: {}", e.getMessage());
            return "{}";
        }
    }
}
