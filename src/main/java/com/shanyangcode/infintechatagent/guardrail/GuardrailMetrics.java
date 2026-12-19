package com.shanyangcode.infintechatagent.guardrail;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * 护栏拦截计数（guardrail_blocked_total{rule}）。静态入口，单测未绑定时静默跳过。
 */
public final class GuardrailMetrics {

    private static volatile MeterRegistry registry;

    private GuardrailMetrics() {
    }

    @Component
    public static class Binder {
        public Binder(ObjectProvider<MeterRegistry> provider) {
            registry = provider.getIfAvailable();
        }
    }

    public static void record(String rule) {
        MeterRegistry current = registry;
        if (current != null && rule != null) {
            current.counter("guardrail_blocked_total", "rule", rule).increment();
        }
    }
}
