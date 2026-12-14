package com.shanyangcode.infintechatagent.ai;

import com.shanyangcode.infintechatagent.memory.TurnContext;
import com.shanyangcode.infintechatagent.memory.TurnContextHolder;
import com.shanyangcode.infintechatagent.Monitor.ToolMetricsCollector;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.agent.tool.ToolSpecifications;
import dev.langchain4j.service.tool.DefaultToolExecutor;
import dev.langchain4j.service.tool.ToolExecutor;
import lombok.extern.slf4j.Slf4j;

import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 本地工具的注册表：每个工具方法包一层「执行前把轮上下文借给当前线程」。
 *
 * <p>为什么需要：流式入口（{@code /streamChat}）里工具是在模型客户端的线程上执行的，
 * {@link TurnContextHolder} 的线程内那份上下文早就不在了 —— 实测表现为模型回答
 * 「保存失败：缺少会话上下文」。LangChain4j 的 {@link ToolExecutor#execute} 第二个入参就是
 * memoryId，正好能按它把上下文从注册表借回来。
 *
 * <p>只用 {@code unbind()} 收尾：注册表要留给流式结束时的 {@code WindowChatMemory} 用。
 */
@Slf4j
public final class TurnBoundTools {

    private TurnBoundTools() {
    }

    /**
     * @param tools 带 {@code @Tool} 方法的对象（RagTool / EmailTool / ProfileTool ...）
     * @return 可直接传给 {@code AiServices.tools(Map)} 的「规格 → 执行器」表
     */
    public static Map<ToolSpecification, ToolExecutor> of(Object... tools) {
        return of(null, tools);
    }

    /**
     * @param metrics 工具调用指标；传 null 表示不埋点（单测里只关心上下文借还时用）
     */
    public static Map<ToolSpecification, ToolExecutor> of(ToolMetricsCollector metrics, Object... tools) {
        Map<ToolSpecification, ToolExecutor> registry = new LinkedHashMap<>();
        for (Object tool : tools) {
            for (Method method : tool.getClass().getMethods()) {
                if (method.getAnnotation(Tool.class) == null) {
                    continue;
                }
                registry.put(ToolSpecifications.toolSpecificationFrom(method),
                        wrapper(tool, method, metrics));
            }
        }
        return registry;
    }

    private static ToolExecutor wrapper(Object tool, Method method, ToolMetricsCollector metrics) {
        ToolExecutor delegate = new DefaultToolExecutor(tool, method);
        String name = method.getName();
        return (ToolExecutionRequest request, Object memoryId) -> {
            long start = System.nanoTime();
            boolean success = false;
            TurnContext ctx = resolve(memoryId);
            boolean borrowed = false;
            if (ctx != null && TurnContextHolder.get() == null) {
                TurnContextHolder.bind(ctx);
                borrowed = true;
            }
            try {
                String output = delegate.execute(request, memoryId);
                success = true;
                return output;
            } finally {
                if (borrowed) {
                    TurnContextHolder.unbind();
                }
                if (metrics != null) {
                    metrics.recordCall(name, success, (System.nanoTime() - start) / 1_000_000);
                }
            }
        };
    }

    private static TurnContext resolve(Object memoryId) {
        if (memoryId == null) {
            return null;
        }
        TurnContext ctx = TurnContextHolder.get(String.valueOf(memoryId));
        if (ctx == null) {
            log.debug("工具执行时找不到轮上下文 memoryId={}", memoryId);
        }
        return ctx;
    }
}
