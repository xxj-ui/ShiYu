package com.shanyangcode.infintechatagent.ai;

import com.shanyangcode.infintechatagent.memory.TurnContext;
import com.shanyangcode.infintechatagent.memory.TurnContextHolder;
import com.shanyangcode.infintechatagent.memory.env.ClientEnv;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.service.tool.ToolExecutor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 工具执行前的上下文借用：模拟流式入口「工具跑在别的线程」的场景。
 */
class TurnBoundToolsTest {

    /** 只关心「当前线程能不能看到轮上下文」 */
    static class ProbeTool {
        @Tool("返回当前线程能否看到轮上下文")
        public String probe(@P("占位参数") String ignored) {
            TurnContext ctx = TurnContextHolder.get();
            return ctx == null ? "null" : ctx.getUserId() + ":" + ctx.getSessionId();
        }
    }

    private static final TurnContext CTX = new TurnContext(
            7L, 8L, ClientEnv.defaults(), 0, 1, System.currentTimeMillis());

    @AfterEach
    void tearDown() {
        TurnContextHolder.clear();
    }

    private static ToolExecutor executorOf(Map<ToolSpecification, ToolExecutor> registry) {
        return registry.entrySet().stream()
                .filter(e -> "probe".equals(e.getKey().name()))
                .map(Map.Entry::getValue)
                .findFirst()
                .orElseThrow(() -> new AssertionError("没注册到工具 probe"));
    }

    private static ToolExecutionRequest request() {
        return ToolExecutionRequest.builder()
                .id("call-1")
                .name("probe")
                .arguments("{\"ignored\":\"x\"}")
                .build();
    }

    @Test
    @DisplayName("别线程执行：按 memoryId 借到上下文，执行完只解绑线程内那份")
    void bindsContextOnForeignThread() throws Exception {
        ToolExecutor executor = executorOf(TurnBoundTools.of(new ProbeTool()));
        TurnContextHolder.set(CTX);
        TurnContextHolder.unbind(); // 模拟控制器线程的 ThreadLocal 在工具线程上不可见

        AtomicReference<String> seen = new AtomicReference<>();
        AtomicBoolean leaked = new AtomicBoolean(true);
        Thread worker = new Thread(() -> {
            seen.set(executor.execute(request(), "7:8"));
            leaked.set(TurnContextHolder.get() != null); // 执行完线程内必须已解绑
        });
        worker.start();
        worker.join(5000);

        assertEquals("7:8", seen.get(), "工具执行时应该能看到轮上下文");
        assertFalse(leaked.get(), "执行完不该把上下文留在工具线程上");
        assertNotNull(TurnContextHolder.get("7:8"), "注册表里的上下文必须保留，供流式收尾使用");
    }

    @Test
    @DisplayName("memoryId 对不上时不凭空造上下文")
    void unknownMemoryIdLeavesThreadUntouched() {
        ToolExecutor executor = executorOf(TurnBoundTools.of(new ProbeTool()));

        assertEquals("null", executor.execute(request(), "404:404"));
        assertNull(TurnContextHolder.get(), "找不到上下文就不该绑定");
    }

    @Test
    @DisplayName("注册表只收带 @Tool 的方法")
    void registersOnlyAnnotatedMethods() {
        Map<ToolSpecification, ToolExecutor> registry = TurnBoundTools.of(new ProbeTool());

        assertEquals(1, registry.size());
        assertNotNull(registry.keySet().stream().filter(s -> "probe".equals(s.name())).findFirst().orElse(null));
    }
}
