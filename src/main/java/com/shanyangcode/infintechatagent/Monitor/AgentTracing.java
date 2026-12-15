package com.shanyangcode.infintechatagent.Monitor;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.function.Consumer;
import java.util.function.Function;

/**
 * 链路追踪埋点的统一入口（Micrometer Tracing → OpenTelemetry → Tempo）。
 *
 * <p>做成静态工具 + 启动时绑定，是因为埋点散在 static 工厂（{@code TurnBoundTools}）、
 * 手写 new 的对象（工具包装器）和单元测试直接构造的类里，构造器注入会波及一大堆测试；
 * 没绑定时退化成 {@link Tracer#NOOP}，测试照常跑。
 *
 * <p>跨线程时用显式父 span：{@link #traced(String, Span, Function)} / {@link #start(String, Span)}，
 * 父 span 由 {@code TurnContext.traceParent} 携带（三路识别线程池、模型回调线程、工具执行线程都靠它）。
 */
public final class AgentTracing {

    private static volatile Tracer tracer = Tracer.NOOP;

    private AgentTracing() {
    }

    /** Spring 启动时把自动配置的 Tracer 绑进来 */
    @Component
    public static class Binder {
        public Binder(ObjectProvider<Tracer> provider) {
            AgentTracing.bind(provider.getIfAvailable());
        }
    }

    static void bind(Tracer t) {
        tracer = t == null ? Tracer.NOOP : t;
    }

    /** 是否接了真正的 tracer（单测/未启用时为 false，热路径可跳过埋点开销） */
    public static boolean enabled() {
        return tracer != Tracer.NOOP;
    }

    /** 当前线程的 span；不在任何 span 里时为 null */
    public static Span current() {
        return tracer.currentSpan();
    }

    /** 取当前 traceId（写日志/返回给调用方用），没有则 null */
    public static String currentTraceId() {
        Span span = tracer.currentSpan();
        return span == null ? null : span.context().traceId();
    }

    /** 以当前上下文为父开子 span */
    public static Span start(String name) {
        return start(name, null);
    }

    /** 以指定 span 为父开子 span（parent 为 null 时等同 current） */
    public static Span start(String name, Span parent) {
        Span span = parent == null ? tracer.nextSpan() : tracer.nextSpan(parent);
        return span.name(name).start();
    }

    /** 把 span 设为当前线程的 current span（工具 / 识别分支内部调用别的东西时带上） */
    public static Tracer.SpanInScope withSpan(Span span) {
        return tracer.withSpan(span);
    }

    public static <T> T traced(String name, Function<Span, T> body) {
        return traced(name, null, body);
    }

    public static <T> T traced(String name, Span parent, Function<Span, T> body) {
        Span span = start(name, parent);
        try (Tracer.SpanInScope ignored = tracer.withSpan(span)) {
            return body.apply(span);
        } catch (RuntimeException e) {
            span.error(e).tag("error", "true");
            throw e;
        } finally {
            span.end();
        }
    }

    public static void tracedRun(String name, Span parent, Consumer<Span> body) {
        traced(name, parent, span -> {
            body.accept(span);
            return null;
        });
    }
}
