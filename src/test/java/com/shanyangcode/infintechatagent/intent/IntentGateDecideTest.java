package com.shanyangcode.infintechatagent.intent;

import com.shanyangcode.infintechatagent.intent.model.ClarityResult;
import com.shanyangcode.infintechatagent.intent.model.Emotion;
import com.shanyangcode.infintechatagent.intent.model.IntentResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 合并规则（设计 §4.4）：澄清短路 → 候选激活 skill → unknown 兜底 → 情绪 urgent */
class IntentGateDecideTest {

    private static final long USER_ID = 1L;
    private static final long SESSION_ID = 100L;

    private com.shanyangcode.infintechatagent.intent.IntentGate gate;
    private com.shanyangcode.infintechatagent.intent.SkillCatalog skills;
    private com.shanyangcode.infintechatagent.Monitor.IntentMetricsCollector metrics;
    private com.shanyangcode.infintechatagent.memory.TurnContext ctx;

    @BeforeEach
    void setUp() {
        skills = new com.shanyangcode.infintechatagent.intent.SkillCatalog(new com.fasterxml.jackson.databind.ObjectMapper());
        metrics = new com.shanyangcode.infintechatagent.Monitor.IntentMetricsCollector(
                new io.micrometer.core.instrument.simple.SimpleMeterRegistry());
        com.shanyangcode.infintechatagent.config.IntentProperties properties =
                new com.shanyangcode.infintechatagent.config.IntentProperties();
        gate = new com.shanyangcode.infintechatagent.intent.IntentGate(properties, null, null, skills, null, null, metrics);
        ctx = new com.shanyangcode.infintechatagent.memory.TurnContext(
                USER_ID, SESSION_ID, com.shanyangcode.infintechatagent.memory.env.ClientEnv.defaults(),
                0, 1, System.currentTimeMillis());
    }

    private static com.shanyangcode.infintechatagent.intent.RecognitionOutcome outcome(
            IntentResult intent, ClarityResult clarity, Emotion emotion, Set<String> degraded) {
        return new com.shanyangcode.infintechatagent.intent.RecognitionOutcome(intent, clarity, emotion, degraded);
    }

    @Test
    void clarifyShortCircuits() {
        Optional<String> result = gate.decide(ctx, outcome(
                new IntentResult("ticket", java.util.List.of()),
                new ClarityResult(true, "请提供订单号或工单号"), Emotion.NEUTRAL, Set.of()));

        assertTrue(result.isPresent());
        assertTrue(result.get().contains("订单号"));
        assertTrue("clarify".equals(ctx.getRoute()));
        assertTrue(ctx.getActiveSkills().isEmpty());
    }

    @Test
    void candidateActivatesSkillsIncludingRelated() {
        Optional<String> result = gate.decide(ctx, outcome(
                new IntentResult("order", java.util.List.of("goods")),
                new ClarityResult(false, ""), Emotion.DISSATISFIED, Set.of()));

        assertFalse(result.isPresent());
        assertTrue("recognition".equals(ctx.getRoute()));
        assertTrue(ctx.getActiveSkills().containsAll(Set.of("order", "goods")));
        assertFalse(ctx.isToolFallback());
    }

    @Test
    void unknownFallsBackToFullTools() {
        Optional<String> result = gate.decide(ctx, outcome(
                new IntentResult("unknown", java.util.List.of()),
                new ClarityResult(false, ""), Emotion.NEUTRAL, Set.of()));

        assertFalse(result.isPresent());
        assertTrue("fallback".equals(ctx.getRoute()));
        assertTrue(ctx.isToolFallback());
        assertTrue(ctx.getActiveSkills().isEmpty());
    }

    @Test
    void degradedIntentFallsBackToFullTools() {
        Optional<String> result = gate.decide(ctx, outcome(
                new IntentResult("order", java.util.List.of()),
                new ClarityResult(false, ""), Emotion.NEUTRAL, Set.of("intent")));

        assertFalse(result.isPresent());
        assertTrue("fallback".equals(ctx.getRoute()));
        assertTrue(ctx.isToolFallback());
    }

    @Test
    void angrySetsUrgentFlag() {
        gate.decide(ctx, outcome(
                new IntentResult("ticket", java.util.List.of()),
                new ClarityResult(false, ""), Emotion.ANGRY, Set.of()));

        assertTrue(ctx.isUrgent());
        assertTrue("recognition".equals(ctx.getRoute()));
    }

    @Test
    void policyCandidateKeepsGeneralToolsOnly() {
        gate.decide(ctx, outcome(
                new IntentResult("policy", java.util.List.of()),
                new ClarityResult(false, ""), Emotion.NEUTRAL, Set.of()));

        assertTrue("recognition".equals(ctx.getRoute()));
        assertTrue(ctx.getActiveSkills().isEmpty());
        assertFalse(ctx.isToolFallback());
    }
}
