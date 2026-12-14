package com.shanyangcode.infintechatagent.Monitor;

import com.shanyangcode.infintechatagent.business.BusinessFailure;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * 工具指标单测：成功/失败计数与耗时、业务失败按四类语义分标签。
 *
 * <p>指标是"要不要上意图分类器"的判据，标签写错就白做了，所以这里断言标签而不是只看总和。
 */
class ToolMetricsCollectorTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final ToolMetricsCollector collector = new ToolMetricsCollector(registry);

    @Test
    @DisplayName("成功一次、失败一次：计数各 1，耗时计时器各 1 次")
    void countsSuccessAndFailure() {
        collector.recordCall("queryProduct", true, 120);
        collector.recordCall("queryProduct", false, 80);

        assertEquals(1.0, counter("queryProduct", "success"), 1e-9);
        assertEquals(1.0, counter("queryProduct", "failure"), 1e-9);

        var successes = registry.find("tool_call_duration_seconds")
                .tag("tool", "queryProduct").tag("status", "success").timer();
        assertNotNull(successes, "耗时计时器要带 tool 与 status 两个标签");
        assertEquals(1L, successes.count());
    }

    @Test
    @DisplayName("不同工具各自计数，不互相污染")
    void separatesTools() {
        collector.recordCall("getOrder", true, 10);
        collector.recordCall("webSearchPro", true, 20);

        assertEquals(1.0, counter("getOrder", "success"), 1e-9);
        assertEquals(1.0, counter("webSearchPro", "success"), 1e-9);
    }

    @Test
    @DisplayName("业务失败按四类语义分标签累计")
    void recordsBusinessFailureTypes() {
        collector.recordBusinessFailure("createTicket", BusinessFailure.UPSTREAM_ERROR);
        collector.recordBusinessFailure("createTicket", BusinessFailure.UPSTREAM_ERROR);
        collector.recordBusinessFailure("createTicket", BusinessFailure.NOT_FOUND);

        var upstream = registry.find("tool_business_failures_total")
                .tag("tool", "createTicket").tag("type", "upstream_error").counter();
        var notFound = registry.find("tool_business_failures_total")
                .tag("tool", "createTicket").tag("type", "not_found").counter();

        assertNotNull(upstream);
        assertNotNull(notFound);
        assertEquals(2.0, upstream.count(), 1e-9);
        assertEquals(1.0, notFound.count(), 1e-9);
    }

    private double counter(String tool, String status) {
        var found = registry.find("tool_calls_total").tag("tool", tool).tag("status", status).counter();
        return found == null ? 0.0 : found.count();
    }
}
