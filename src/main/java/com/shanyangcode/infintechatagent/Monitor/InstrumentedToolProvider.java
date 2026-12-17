package com.shanyangcode.infintechatagent.Monitor;

import com.shanyangcode.infintechatagent.memory.TurnContext;
import com.shanyangcode.infintechatagent.memory.TurnContextHolder;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.service.tool.ToolExecutor;
import com.shanyangcode.infintechatagent.Monitor.AgentTracing;
import dev.langchain4j.service.tool.ToolProvider;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import dev.langchain4j.service.tool.ToolProviderRequest;
import dev.langchain4j.service.tool.ToolProviderResult;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 给远程工具（MCP）加指标：包在 {@link ToolProvider} 外层，不侵入 MCP 客户端的装配。
 *
 * <p>本地工具走 {@code TurnBoundTools.of(...)} 那层埋点，远程工具走这里，
 * 两条路径都落到 {@code tool_calls_total} 同一组序列，按 {@code tool} 标签区分。
 */
public class InstrumentedToolProvider implements ToolProvider {

    private final ToolProvider delegate;
    private final ToolMetricsCollector metrics;

    public InstrumentedToolProvider(ToolProvider delegate, ToolMetricsCollector metrics) {
        this.delegate = delegate;
        this.metrics = metrics;
    }

    @Override
    public ToolProviderResult provideTools(ToolProviderRequest request) {
        ToolProviderResult result = delegate.provideTools(request);
        if (result == null || result.tools() == null || result.tools().isEmpty()) {
            return result;
        }
        Map<ToolSpecification, ToolExecutor> wrapped = new LinkedHashMap<>();
        result.tools().forEach((specification, executor) ->
                wrapped.put(specification, instrument(specification.name(), executor)));
        return new ToolProviderResult(wrapped);
    }

    private ToolExecutor instrument(String toolName, ToolExecutor executor) {
        return (ToolExecutionRequest request, Object memoryId) -> {
            long start = System.nanoTime();
            boolean success = false;
            TurnContext ctx = memoryId == null ? null : TurnContextHolder.get(String.valueOf(memoryId));
            if (ctx != null) {
                AgentTracing.setIdentity(ctx.getSessionId(), ctx.getUserId());
            }
            Span parent = ctx != null && ctx.getTraceParent() != null ? ctx.getTraceParent() : AgentTracing.current();
            Span span = AgentTracing.start("tool." + toolName, parent);
            span.tag("tool", toolName).tag("remote", "mcp");
            try (Tracer.SpanInScope ignored = AgentTracing.withSpan(span)) {
                String output = executor.execute(request, memoryId);
                success = true;
                span.tag("ok", "true");
                return output;
            } catch (RuntimeException ex) {
                span.error(ex).tag("ok", "false");
                throw ex;
            } finally {
                long elapsedMs = (System.nanoTime() - start) / 1_000_000;
                span.tag("duration_ms", String.valueOf(elapsedMs));
                span.end();
                AgentTracing.clearIdentity();
                if (ctx != null) {
                    ctx.recordToolCall(toolName, success, elapsedMs);
                }
                metrics.recordCall(toolName, success, elapsedMs);
            }
        };
    }
}
