package com.shanyangcode.infintechatagent.intent;

import com.shanyangcode.infintechatagent.Monitor.AgentTracing;
import com.shanyangcode.infintechatagent.Monitor.IntentMetricsCollector;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import com.shanyangcode.infintechatagent.config.IntentProperties;
import com.shanyangcode.infintechatagent.intent.model.ClarityResult;
import com.shanyangcode.infintechatagent.intent.model.Emotion;
import com.shanyangcode.infintechatagent.intent.model.IntentResult;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/**
 * 三路并发识别（设计 §4.2）：意图 / 澄清 / 情绪各自一个 prompt，共享一个 deadline。
 *
 * <p>某一路超时、输出非法或抛错 → 该路用默认值并记进 degraded；本方法不抛异常（识别是增强，不是闸门）。
 */
@Component
@Slf4j
public class RecognitionService {

    private final RecognitionClient client;
    private final IntentProperties properties;
    private final IntentMetricsCollector metrics;
    private final ExecutorService pool;

    public RecognitionService(RecognitionClient client, IntentProperties properties,
                              IntentMetricsCollector metrics) {
        this.client = client;
        this.properties = properties;
        this.metrics = metrics;
        int size = Math.max(1, properties.getRecognition().getPoolSize());
        this.pool = Executors.newFixedThreadPool(size, runnable -> {
            Thread thread = new Thread(runnable, "intent-recognition");
            thread.setDaemon(true);
            return thread;
        });
    }

    /**
     * @param prompt  当前用户消息
     * @param context 最近对话文本（可为空）；只给意图与澄清两路，情绪只看当前消息
     */
    public RecognitionOutcome recognize(String prompt, String context) {
        return recognize(prompt, context, null, null);
    }

    /**
     * @param sessionId 会话 id（只用于给分支 span 打 Langfuse 会话属性，可空）
     * @param userId    用户 id（同上，可空）
     */
    public RecognitionOutcome recognize(String prompt, String context, Long sessionId, Long userId) {
        String userText = withContext(prompt, context);
        long deadlineNanos = System.nanoTime()
                + properties.getRecognition().getTimeoutMs() * 1_000_000L;
        Set<String> degraded = new LinkedHashSet<>();
        // 三路分支在别的线程跑：显式拿走当前 span 当父节点，不依赖 ThreadLocal 传播
        Span parentSpan = AgentTracing.current();

        CompletableFuture<IntentResult> intentFuture = CompletableFuture.supplyAsync(
                () -> timed(RecognitionOutcome.BRANCH_INTENT, parentSpan, sessionId, userId, () -> client.recognizeIntent(userText)), pool);
        CompletableFuture<ClarityResult> clarifyFuture = CompletableFuture.supplyAsync(
                () -> timed(RecognitionOutcome.BRANCH_CLARIFY, parentSpan, sessionId, userId, () -> client.clarify(userText)), pool);
        CompletableFuture<Emotion> emotionFuture = properties.getRecognition().isEmotionEnabled()
                ? CompletableFuture.supplyAsync(
                () -> timed(RecognitionOutcome.BRANCH_EMOTION, parentSpan, sessionId, userId, () -> client.emotion(prompt)), pool)
                : null;

        IntentResult intent = await(RecognitionOutcome.BRANCH_INTENT, intentFuture, deadlineNanos, degraded,
                new IntentResult(IntentCandidateCatalog.UNKNOWN, List.of()));
        ClarityResult clarity = await(RecognitionOutcome.BRANCH_CLARIFY, clarifyFuture, deadlineNanos, degraded,
                new ClarityResult(false, ""));
        Emotion emotion = emotionFuture == null
                ? Emotion.UNKNOWN
                : await(RecognitionOutcome.BRANCH_EMOTION, emotionFuture, deadlineNanos, degraded, Emotion.UNKNOWN);

        return new RecognitionOutcome(intent, clarity, emotion, degraded);
    }

    private <T> T await(String branch, CompletableFuture<T> future, long deadlineNanos,
                        Set<String> degraded, T defaultValue) {
        long remaining = Math.max(deadlineNanos - System.nanoTime(), 0L);
        try {
            return future.get(remaining, TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            degraded.add(branch);
            metrics.recordRecognitionFailure(branch, "timeout");
            log.warn("[IntentGate] 识别超时 branch={} timeoutMs={}",
                    branch, properties.getRecognition().getTimeoutMs());
            return defaultValue;
        } catch (ExecutionException e) {
            degraded.add(branch);
            Throwable cause = e.getCause() == null ? e : e.getCause();
            String reason = cause instanceof IllegalArgumentException ? "invalid" : "error";
            metrics.recordRecognitionFailure(branch, reason);
            log.warn("[IntentGate] 识别失败 branch={} reason={}: {}", branch, reason, String.valueOf(cause));
            return defaultValue;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            degraded.add(branch);
            metrics.recordRecognitionFailure(branch, "error");
            return defaultValue;
        }
    }

    private <T> T timed(String branch, Span parentSpan, Long sessionId, Long userId, Supplier<T> supplier) {
        long start = System.nanoTime();
        boolean success = false;
        // 没接 tracer（单测 / tracing 关闭）时不建 span，避免给 2.5s deadline 增加无谓开销
        if (!AgentTracing.enabled()) {
            try {
                T value = supplier.get();
                success = true;
                return value;
            } finally {
                metrics.recordRecognitionDuration(branch, success, (System.nanoTime() - start) / 1_000_000);
            }
        }
        Span span = AgentTracing.start("recognize." + branch, parentSpan, sessionId, userId);
        span.tag("branch", branch);
        try (Tracer.SpanInScope ignored = AgentTracing.withSpan(span)) {
            T value = supplier.get();
            success = true;
            span.tag("status", "success");
            return value;
        } catch (RuntimeException e) {
            span.error(e).tag("status", "error");
            throw e;
        } finally {
            span.end();
            metrics.recordRecognitionDuration(branch, success, (System.nanoTime() - start) / 1_000_000);
        }
    }

    private static String withContext(String prompt, String context) {
        if (context == null || context.isBlank()) {
            return prompt;
        }
        return "【最近对话】\n" + context.strip() + "\n\n【当前用户消息】\n" + prompt;
    }

    @PreDestroy
    public void shutdown() {
        pool.shutdownNow();
    }
}
