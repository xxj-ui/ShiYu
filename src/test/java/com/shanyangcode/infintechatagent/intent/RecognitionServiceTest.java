package com.shanyangcode.infintechatagent.intent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shanyangcode.infintechatagent.Monitor.IntentMetricsCollector;
import com.shanyangcode.infintechatagent.config.IntentProperties;
import com.shanyangcode.infintechatagent.intent.model.ClarityResult;
import com.shanyangcode.infintechatagent.intent.model.Emotion;
import com.shanyangcode.infintechatagent.intent.model.IntentResult;
import dev.langchain4j.model.chat.ChatModel;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/** 三路并发识别（设计 §4.2 / §4.5）：成功合并 + 超时 / 非法 / 关闭情绪的降级语义 */
class RecognitionServiceTest {

    /** 可编程桩：按需返回或抛错 / 睡眠 */
    private static class StubClient extends RecognitionClient {
        IntentResult intent = new IntentResult("order", List.of());
        ClarityResult clarity = new ClarityResult(false, "");
        Emotion emotion = Emotion.NEUTRAL;
        RuntimeException intentError;
        long intentSleepMs;

        StubClient() {
            super(mock(ChatModel.class), new ObjectMapper());
        }

        @Override
        public IntentResult recognizeIntent(String prompt) {
            if (intentSleepMs > 0) {
                try {
                    Thread.sleep(intentSleepMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("interrupted");
                }
            }
            if (intentError != null) {
                throw intentError;
            }
            return intent;
        }

        @Override
        public ClarityResult clarify(String prompt) {
            return clarity;
        }

        @Override
        public Emotion emotion(String prompt) {
            return emotion;
        }
    }

    private static IntentProperties props(long timeoutMs, boolean emotionEnabled) {
        IntentProperties properties = new IntentProperties();
        properties.getRecognition().setTimeoutMs(timeoutMs);
        properties.getRecognition().setEmotionEnabled(emotionEnabled);
        return properties;
    }

    private static IntentMetricsCollector metrics() {
        return new IntentMetricsCollector(new SimpleMeterRegistry());
    }

    @Test
    @DisplayName("三路都成功 → 合并结果，无 degraded")
    void successMergesThreeBranches() {
        StubClient client = new StubClient();
        client.intent = new IntentResult("ticket", List.of("order"));
        client.clarity = new ClarityResult(true, "请提供订单号");
        client.emotion = Emotion.ANGRY;

        RecognitionOutcome outcome = new RecognitionService(client, props(2000, true), metrics())
                .recognize("我买的加湿器漏水了", "");

        assertEquals("ticket", outcome.intent().primary());
        assertEquals(List.of("order"), outcome.intent().related());
        assertTrue(outcome.clarity().needsClarification());
        assertEquals(Emotion.ANGRY, outcome.emotion());
        assertTrue(outcome.degraded().isEmpty());
    }

    @Test
    @DisplayName("意图路超时 → degraded=intent，primary 兜底 unknown")
    void intentTimeoutDegrades() {
        StubClient client = new StubClient();
        client.intentSleepMs = 1500;

        RecognitionOutcome outcome = new RecognitionService(client, props(80, true), metrics())
                .recognize("我上周买的加湿器漏水了", "");

        assertEquals("unknown", outcome.intent().primary());
        assertTrue(outcome.degraded().contains("intent"));
        assertFalse(outcome.degraded().contains("clarify"));
    }

    @Test
    @DisplayName("意图路输出非法 → degraded=intent")
    void invalidIntentDegrades() {
        StubClient client = new StubClient();
        client.intentError = new IllegalArgumentException("primary 不在候选表内: refund");

        RecognitionOutcome outcome = new RecognitionService(client, props(1000, true), metrics())
                .recognize("我要退款", "");

        assertEquals("unknown", outcome.intent().primary());
        assertTrue(outcome.degraded().contains("intent"));
    }

    @Test
    @DisplayName("关闭情绪识别 → 不调该路、情绪 UNKNOWN、不算 degraded")
    void emotionDisabled() {
        StubClient client = new StubClient();
        client.emotion = Emotion.ANGRY;

        RecognitionOutcome outcome = new RecognitionService(client, props(1000, false), metrics())
                .recognize("你好", "");

        assertEquals(Emotion.UNKNOWN, outcome.emotion());
        assertTrue(outcome.degraded().isEmpty());
    }
}
