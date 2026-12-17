package com.shanyangcode.infintechatagent.Monitor;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ChatMessageType;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.listener.ChatModelErrorContext;
import dev.langchain4j.model.chat.listener.ChatModelListener;
import dev.langchain4j.model.chat.listener.ChatModelRequestContext;
import dev.langchain4j.model.chat.listener.ChatModelResponseContext;
import dev.langchain4j.model.output.TokenUsage;
import io.micrometer.tracing.Span;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;




@Component
@Slf4j
public class AiModelMonitorListener implements ChatModelListener {

    // 定义一个 Key，用于在请求和响应之间传递开始时间
    private static final String START_TIME_KEY = "request_start_time";

    private static final String MONITOR_CONTEXT_KEY = "monitor_context";

    private static final String SPAN_KEY = "llm_span";

    @Resource
    private AiModelMetricsCollector aiModelMetricsCollector;

    /** 是否把 prompt / 回答正文写进 span（Langfuse 展示用；云端会出网，可用 langfuse.capture-content 关掉） */
    @Value("${langfuse.capture-content:true}")
    private boolean captureContent;

    /** 单条正文属性的最大字符数，超出截断并标记 */
    @Value("${langfuse.max-content-chars:8192}")
    private int maxContentChars;

    @Resource
    private ObjectMapper objectMapper;


    @Override
    public void onRequest(ChatModelRequestContext requestContext) {
        requestContext.attributes().put(START_TIME_KEY, Instant.now());
        // 从监控上下文中获取信息
        MonitorContext context = MonitorContextHolder.getContext();
        String modelNameForSpan = requestContext.chatRequest().modelName();
        Span parent = context != null && context.getTraceParent() != null
                ? context.getTraceParent() : AgentTracing.current();
        Span llmSpan = AgentTracing.start("llm.call", parent);
        llmSpan.tag("model", String.valueOf(modelNameForSpan));
        // Langfuse 按 OpenTelemetry GenAI 约定把带 gen_ai.* 属性的 span 识别成 Generation（input/output、token、成本）
        llmSpan.tag("gen_ai.request.model", String.valueOf(modelNameForSpan))
                .tag("gen_ai.operation.name", "chat");
        requestContext.attributes().put(SPAN_KEY, llmSpan);

        if (context == null) {
            // 记录错误日志
            log.error("MonitorContext is null when processing request");
            return;
        }
        String userId = context.getUserId() != null ? context.getUserId().toString() : "unknown";
        String sessionId = context.getSessionId() != null ? context.getSessionId().toString() : "unknown";
        AgentTracing.tagIdentity(llmSpan, context.getSessionId(), context.getUserId());
        requestContext.attributes().put(MONITOR_CONTEXT_KEY, context);
        if (captureContent) {
            String prompt = serializeMessages(requestContext.chatRequest().messages());
            if (prompt != null) {
                llmSpan.tag("gen_ai.prompt", prompt);
            }
        }
        // 获取模型名称
        String modelName = requestContext.chatRequest().modelName();

        log.info(">>> AI请求开始 | 用户: {} | 会话: {} | 模型: {}", userId, sessionId, modelName);
        // 记录请求指标
        aiModelMetricsCollector.recordRequest(userId, sessionId, modelName, "started");
    }

    @Override
    public void onResponse(ChatModelResponseContext responseContext) {
        String modelName = responseContext.chatResponse().metadata().modelName();
        // 从属性中获取监控信息（由 onRequest 方法存储）
        Map<Object, Object> attributes = responseContext.attributes();
        // 1. 从监控上下文中获取信息
        MonitorContext context = (MonitorContext) attributes.get(MONITOR_CONTEXT_KEY);
        // 2. 计算耗时
        Duration durationMs = calculateDuration(attributes);
        // 3. 获取 Token 使用情况
        TokenUsage tokenUsage = responseContext.chatResponse().metadata().tokenUsage();
        String completion = captureContent ? truncate(extractText(responseContext)) : null;

        if (context == null) {
            endLlmSpan(attributes, "success", tokenUsage, durationMs, completion);
            log.warn("监控上下文丢失，无法记录响应指标 - Model: {}", responseContext.chatResponse().modelName());
            return;
        }

        String userId = context.getUserId().toString();
        String sessionId = context.getSessionId().toString();

        // 4. 打印格式化日志
        log.info("<<< AI请求成功 | 用户: {} | 会话: {} | 模型: {} | 耗时: {}ms | Tokens: [In:{}, Out:{}, Total:{}]", userId, sessionId, modelName, durationMs.toMillis(), tokenUsage != null ? tokenUsage.inputTokenCount() : 0, tokenUsage != null ? tokenUsage.outputTokenCount() : 0, tokenUsage != null ? tokenUsage.totalTokenCount() : 0);
        endLlmSpan(attributes, "success", tokenUsage, durationMs, completion);
        aiModelMetricsCollector.recordRequest(userId, sessionId, modelName, "success");
        aiModelMetricsCollector.recordResponseTime(userId, sessionId, modelName, durationMs);

        if (tokenUsage != null) {
            aiModelMetricsCollector.recordTokenUsage(userId, sessionId, modelName, "input", tokenUsage.inputTokenCount());
            aiModelMetricsCollector.recordTokenUsage(userId, sessionId, modelName, "output", tokenUsage.outputTokenCount());
            aiModelMetricsCollector.recordTokenUsage(userId, sessionId, modelName, "total", tokenUsage.totalTokenCount());
        }
    }

    @Override
    public void onError(ChatModelErrorContext errorContext) {
        MonitorContext context = MonitorContextHolder.getContext();

        Map<Object, Object> attributes = errorContext.attributes();
        Duration durationMs = calculateDuration(attributes);

        if (context == null) {
            // 尝试从 attributes 补救
            context = (MonitorContext) errorContext.attributes().get(MONITOR_CONTEXT_KEY);
        }

        if (context == null) {
            log.warn("监控上下文丢失，无法记录错误指标 - Error: {}", errorContext.error().getMessage());
            return;
        }

        String userId = context.getUserId().toString();
        String sessionId = context.getSessionId().toString();
        String modelName = errorContext.chatRequest().modelName();
        String errorMessage = errorContext.error().getMessage();
        log.error("AI 请求失败 | 耗时: {}ms | 错误原因: {}", durationMs.toMillis(), errorContext.error().getMessage());
        endLlmSpanOnError(attributes, errorContext.error(), durationMs);

        // 记录失败请求
        aiModelMetricsCollector.recordRequest(userId, sessionId, modelName, "error");
        aiModelMetricsCollector.recordError(userId, sessionId, modelName, errorMessage);
        aiModelMetricsCollector.recordResponseTime(userId, sessionId, modelName, durationMs);
    }

    /** 收尾 llm span：成功（带 token 用量与回答正文） */
    private void endLlmSpan(Map<Object, Object> attributes, String status, TokenUsage usage, Duration duration, String completion) {
        Object raw = attributes.get(SPAN_KEY);
        if (!(raw instanceof Span span)) {
            return;
        }
        span.tag("status", status);
        if (duration != null) {
            span.tag("duration_ms", String.valueOf(duration.toMillis()));
        }
        if (usage != null) {
            span.tag("input_tokens", String.valueOf(usage.inputTokenCount()));
            span.tag("output_tokens", String.valueOf(usage.outputTokenCount()));
            span.tag("total_tokens", String.valueOf(usage.totalTokenCount()));
            span.tag("gen_ai.usage.input_tokens", String.valueOf(usage.inputTokenCount()));
            span.tag("gen_ai.usage.output_tokens", String.valueOf(usage.outputTokenCount()));
        }
        if (completion != null) {
            span.tag("gen_ai.completion", completion);
        }
        span.end();
    }

    /** 收尾 llm span：失败 */
    private void endLlmSpanOnError(Map<Object, Object> attributes, Throwable error, Duration duration) {
        Object raw = attributes.get(SPAN_KEY);
        if (!(raw instanceof Span span)) {
            return;
        }
        if (error != null) {
            span.error(error);
        }
        span.tag("status", "error");
        if (duration != null) {
            span.tag("duration_ms", String.valueOf(duration.toMillis()));
        }
        span.end();
    }

    /**
     * 从 attributes 中取出开始时间并计算间隔
     */
    private Duration calculateDuration(Map<Object, Object> attributes) {
        Instant startTime = (Instant) attributes.get(START_TIME_KEY);
        if (startTime != null) {
            return Duration.between(startTime, Instant.now());
        }
        return Duration.ZERO;
    }

    /** 请求消息 → Langfuse 可解析的 prompt JSON（只取角色与文本） */
    private String serializeMessages(List<ChatMessage> messages) {
        if (messages == null || messages.isEmpty()) {
            return null;
        }
        List<Map<String, String>> items = new ArrayList<>(messages.size());
        for (ChatMessage message : messages) {
            Map<String, String> item = new LinkedHashMap<>();
            item.put("role", roleOf(message));
            String text = textOf(message);
            item.put("content", text == null ? "" : text);
            items.add(item);
        }
        try {
            return truncate(objectMapper == null ? items.toString() : objectMapper.writeValueAsString(items));
        } catch (Exception e) {
            return truncate(items.toString());
        }
    }

    /** 按消息子类取文本（ChatMessage 接口本身只有 type()） */
    private static String textOf(ChatMessage message) {
        if (message instanceof SystemMessage system) {
            return system.text();
        }
        if (message instanceof UserMessage user) {
            return user.hasSingleText() ? user.singleText() : user.contents().toString();
        }
        if (message instanceof AiMessage ai) {
            return ai.text();
        }
        if (message instanceof ToolExecutionResultMessage tool) {
            return tool.text();
        }
        return message.toString();
    }

    private static String roleOf(ChatMessage message) {
        ChatMessageType type = message.type();
        if (type == null) {
            return "user";
        }
        return switch (type) {
            case AI -> "assistant";
            case SYSTEM -> "system";
            case USER -> "user";
            case TOOL_EXECUTION_RESULT -> "tool";
            default -> type.name().toLowerCase();
        };
    }

    private static String extractText(ChatModelResponseContext responseContext) {
        try {
            AiMessage aiMessage = responseContext.chatResponse().aiMessage();
            return aiMessage == null ? null : aiMessage.text();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** 正文单条截断：避免把整个系统提示词/长回答塞进 span 属性 */
    private String truncate(String s) {
        int max = maxContentChars > 0 ? maxContentChars : 8192;
        if (s == null || s.length() <= max) {
            return s;
        }
        return s.substring(0, max) + "…[truncated]";
    }
}
