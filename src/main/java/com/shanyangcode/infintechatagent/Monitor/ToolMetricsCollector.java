package com.shanyangcode.infintechatagent.Monitor;

import com.shanyangcode.infintechatagent.business.BusinessFailure;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;

/**
 * 工具调用指标（openspec: add-business-tools 第 7 组）。
 *
 * <p>三个序列，都按工具名分组：
 * <ul>
 *   <li>{@code tool_calls_total{tool,status}} —— 成功 / 失败次数与失败率</li>
 *   <li>{@code tool_call_duration_seconds{tool,status}} —— 每次调用的耗时分布</li>
 *   <li>{@code tool_business_failures_total{tool,type}} —— 业务失败再按四类语义细分</li>
 * </ul>
 *
 * <p>为什么要这层：误路由率、工具失败率是判断"要不要上意图分类器"的唯一依据；
 * 也是回答「你怎么衡量 Agent 质量」的硬数据，而不是感觉。
 */
@Component
@RequiredArgsConstructor
public class ToolMetricsCollector {

    private final MeterRegistry meterRegistry;

    private final ConcurrentMap<String, Counter> callCounters = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, Timer> callTimers = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, Counter> businessFailureCounters = new ConcurrentHashMap<>();

    /** 工具执行完成（无论成功失败）时记录一次。 */
    public void recordCall(String tool, boolean success, long elapsedMillis) {
        String status = success ? "success" : "failure";
        callCounters.computeIfAbsent(tool + "|" + status, key -> Counter.builder("tool_calls_total")
                .description("工具调用次数")
                .tag("tool", tool)
                .tag("status", status)
                .register(meterRegistry)).increment();
        callTimers.computeIfAbsent(tool + "|" + status, key -> Timer.builder("tool_call_duration_seconds")
                .description("工具调用耗时")
                .tag("tool", tool)
                .tag("status", status)
                .register(meterRegistry)).record(elapsedMillis, TimeUnit.MILLISECONDS);
    }

    /** 业务失败（超时 / 无权限 / 查不到 / 上游异常）单独计数：这类失败工具内部吃掉了，框架看不到。 */
    public void recordBusinessFailure(String tool, BusinessFailure failure) {
        businessFailureCounters.computeIfAbsent(tool + "|" + failure.name(), key -> Counter.builder("tool_business_failures_total")
                .description("工具业务失败次数（按四类语义）")
                .tag("tool", tool)
                .tag("type", failure.name().toLowerCase())
                .register(meterRegistry)).increment();
    }
}
