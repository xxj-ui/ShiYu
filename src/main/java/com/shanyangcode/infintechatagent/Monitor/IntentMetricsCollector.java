package com.shanyangcode.infintechatagent.Monitor;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;

/**
 * 意图识别指标（设计 §9），与 {@link ToolMetricsCollector} 同风格：
 *
 * <ul>
 *   <li>{@code intent_route_total{layer}} —— faq / clarify / recognition / fallback 占比</li>
 *   <li>{@code intent_recognition_seconds{branch}} —— 三路识别耗时</li>
 *   <li>{@code intent_recognition_failures_total{branch,reason}} —— 降级次数（timeout / invalid / error）</li>
 *   <li>{@code intent_skill_activated_total{skill}} —— 各 skill 激活分布</li>
 *   <li>{@code faq_hit_total{faq_id}} —— 哪些 FAQ 在起作用</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
public class IntentMetricsCollector {

    private final MeterRegistry meterRegistry;

    private final ConcurrentMap<String, Counter> routeCounters = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, Counter> failureCounters = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, Counter> skillCounters = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, Counter> faqCounters = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, Timer> timers = new ConcurrentHashMap<>();

    /** 走了哪条路（一次对话记一次） */
    public void recordRoute(String layer) {
        routeCounters.computeIfAbsent(layer, key -> Counter.builder("intent_route_total")
                .description("意图分流路由次数")
                .tag("layer", key)
                .register(meterRegistry)).increment();
    }

    /** 某一路识别的耗时（完成即记，含失败） */
    public void recordRecognitionDuration(String branch, boolean success, long elapsedMillis) {
        String status = success ? "success" : "failure";
        timers.computeIfAbsent(branch + "|" + status, key -> Timer.builder("intent_recognition_seconds")
                .description("三路识别耗时")
                .tag("branch", branch)
                .tag("status", status)
                .register(meterRegistry)).record(elapsedMillis, TimeUnit.MILLISECONDS);
    }

    /** 某一路识别降级：reason = timeout / invalid / error */
    public void recordRecognitionFailure(String branch, String reason) {
        failureCounters.computeIfAbsent(branch + "|" + reason, key -> Counter.builder("intent_recognition_failures_total")
                .description("三路识别降级次数")
                .tag("branch", branch)
                .tag("reason", reason)
                .register(meterRegistry)).increment();
    }

    public void recordSkillActivated(String skill) {
        skillCounters.computeIfAbsent(skill, key -> Counter.builder("intent_skill_activated_total")
                .description("skill 激活次数")
                .tag("skill", key)
                .register(meterRegistry)).increment();
    }

    public void recordFaqHit(String faqId) {
        faqCounters.computeIfAbsent(faqId, key -> Counter.builder("faq_hit_total")
                .description("FAQ 命中次数")
                .tag("faq_id", key)
                .register(meterRegistry)).increment();
    }
}
