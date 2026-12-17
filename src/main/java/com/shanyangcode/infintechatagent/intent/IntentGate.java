package com.shanyangcode.infintechatagent.intent;

import com.shanyangcode.infintechatagent.Monitor.AgentTracing;
import com.shanyangcode.infintechatagent.Monitor.IntentMetricsCollector;
import com.shanyangcode.infintechatagent.config.IntentProperties;
import com.shanyangcode.infintechatagent.intent.model.ClarityResult;
import com.shanyangcode.infintechatagent.intent.model.Emotion;
import com.shanyangcode.infintechatagent.intent.model.IntentCandidate;
import com.shanyangcode.infintechatagent.intent.model.IntentResult;
import com.shanyangcode.infintechatagent.memory.TurnBuffer;
import com.shanyangcode.infintechatagent.memory.TurnContext;
import com.shanyangcode.infintechatagent.persist.entity.ChatMessageEntity;
import com.shanyangcode.infintechatagent.persist.mapper.ChatMessageMapper;
import com.shanyangcode.infintechatagent.persist.service.ChatTurnService;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 意图识别统一入口（设计 §2.2）：FAQ 快答 → 三路并发识别 → 候选校验 / Skill 激活。
 *
 * <p>接入点：/{@link com.shanyangcode.infintechatagent.controller.AiChatController} 在
 * {@code chatTurnService.begin(...)} 之后、{@code aiChat.chat(...)} 之前调用
 * {@link #directAnswer} 与 {@link #prepare}。
 *
 * <p>不因识别失败报错：任何异常都回落为「全量工具 + 走现状」（{@code toolFallback=true}）。
 */
@Component
@Slf4j
public class IntentGate {

    private static final int RECENT_MESSAGE_LIMIT = 6;
    private static final int CONTEXT_MESSAGE_MAX_CHARS = 200;

    private final IntentProperties properties;
    private final FaqService faqService;
    private final RecognitionService recognitionService;
    private final SkillCatalog skillCatalog;
    private final ChatTurnService chatTurnService;
    private final ChatMessageMapper chatMessageMapper;
    private final IntentMetricsCollector metrics;

    public IntentGate(IntentProperties properties, FaqService faqService,
                      RecognitionService recognitionService, SkillCatalog skillCatalog,
                      ChatTurnService chatTurnService, ChatMessageMapper chatMessageMapper,
                      IntentMetricsCollector metrics) {
        this.properties = properties;
        this.faqService = faqService;
        this.recognitionService = recognitionService;
        this.skillCatalog = skillCatalog;
        this.chatTurnService = chatTurnService;
        this.chatMessageMapper = chatMessageMapper;
        this.metrics = metrics;
    }

    /**
     * 第 1 步：FAQ 精确快答。命中返回答案文本，由调用方 {@link #commitDirect} 落库后直接回复
     * （0 次模型调用）；未命中返回 empty，继续 {@link #prepare}。
     */
    public Optional<String> directAnswer(TurnContext ctx, String prompt) {
        return AgentTracing.traced("intent.faq", ctx.getTraceParent(), span -> {
            AgentTracing.tagIdentity(span, ctx.getSessionId(), ctx.getUserId());
            try {
                if (!properties.isEnabled() || !properties.getFaq().isEnabled()) {
                    span.tag("enabled", "false").tag("hit", "false");
                    return Optional.empty();
                }
                Optional<FaqService.FaqEntry> hit = faqService.find(prompt);
                span.tag("hit", String.valueOf(hit.isPresent()));
                if (hit.isEmpty()) {
                    return Optional.empty();
                }
                FaqService.FaqEntry entry = hit.get();
                ctx.setRoute("faq");
                ctx.setActiveSkills(Set.of());
                ctx.setToolFallback(false);
                metrics.recordRoute("faq");
                metrics.recordFaqHit(entry.id());
                span.tag("faq_id", entry.id());
                log.info("[IntentGate] route=faq id={}", entry.id());
                return Optional.of(entry.answer());
            } catch (Exception e) {
                log.warn("[IntentGate] FAQ 查询异常，继续走识别: {}", e.toString());
                return Optional.empty();
            }
        });
    }

    /**
     * 直答（FAQ 命中 / 澄清短路）的落库：写缓冲（user + ai），落 user 行；
     * 轮末仍由控制器 {@code closeTurn} 走 {@code chatTurnService.finish}。
     */
    public void commitDirect(TurnContext ctx, String prompt, String answer) {
        try {
            ctx.getBuffer().add(new UserMessage(prompt));
            ctx.getBuffer().add(new AiMessage(answer));
            chatTurnService.persistUser(ctx);
        } catch (Exception e) {
            log.warn("[IntentGate] 直答落库失败 session={}: {}", ctx.getSessionId(), e.toString());
        }
    }

    /**
     * 第 2~4 步：三路并发识别 → 合并。
     *
     * @return present = 澄清短路的追问文本（调用方 {@link #commitDirect} 后直接回复，
     * 不激活 skill、不调主模型）；empty = 继续走主调用（此时 ctx 上已写好 activeSkills / urgent）
     */
    public Optional<String> prepare(TurnContext ctx, String prompt) {
        return AgentTracing.traced("intent.recognition", ctx.getTraceParent(), span -> {
            AgentTracing.tagIdentity(span, ctx.getSessionId(), ctx.getUserId());
            try {
                if (!properties.isEnabled() || !properties.getRecognition().isEnabled()) {
                    fallback(ctx, "disabled");
                    span.tag("degraded", "disabled");
                    return Optional.empty();
                }
                RecognitionOutcome outcome = recognitionService.recognize(prompt, recentContext(ctx),
                        ctx.getSessionId(), ctx.getUserId());
                Optional<String> clarify = decide(ctx, outcome);
                span.tag("intent", String.valueOf(ctx.getIntent()))
                        .tag("emotion", String.valueOf(ctx.getEmotion()))
                        .tag("route", String.valueOf(ctx.getRoute()))
                        .tag("skills", String.join(",", ctx.getActiveSkills()))
                        .tag("degraded", String.join(",", outcome.degraded()));
                if (clarify.isPresent()) {
                    span.event("clarify.shortcircuit");
                    span.tag("clarify_question_len", String.valueOf(clarify.get().length()));
                }
                return clarify;
            } catch (Exception e) {
                log.warn("[IntentGate] 前置识别异常，按现状继续: {}", e.toString());
                fallback(ctx, "error");
                return Optional.empty();
            }
        });
    }

    /**
     * 合并规则（设计 §4.4，优先级从高到低）：
     * 1. 澄清短路 → 直接返回追问
     * 2. 候选有效 → 激活 primary + related 的 skill
     * 3. unknown / 意图路降级 → 不激活 skill，工具集全量（现状）
     * 4. 情绪 ANGRY → urgent（提示词追加安抚 + 建单优先级）
     *
     * <p>包可见便于单测（不需要 DB / 模型）。
     */
    Optional<String> decide(TurnContext ctx, RecognitionOutcome outcome) {
        IntentResult intent = outcome.intent();
        String primary = intent == null ? null : intent.primary();
        ctx.setIntent(primary);
        Emotion emotion = outcome.emotion() == null ? Emotion.UNKNOWN : outcome.emotion();
        ctx.setEmotion(emotion.name());
        if (emotion == Emotion.ANGRY) {
            ctx.setUrgent(true);
        }

        // 1) 澄清短路
        ClarityResult clarity = outcome.clarity();
        if (clarity != null && clarity.needsClarification()) {
            ctx.setRoute("clarify");
            ctx.setToolFallback(false);
            ctx.setActiveSkills(Set.of());
            metrics.recordRoute("clarify");
            log.info("[IntentGate] route=clarify intent={} emotion={} degraded={} question={}",
                    primary, emotion, outcome.degraded(), clarity.question());
            return Optional.of(clarity.question());
        }

        // 2) 候选 → skill
        if (!outcome.intentDegraded() && primary != null
                && !IntentCandidateCatalog.UNKNOWN.equals(primary)) {
            IntentCandidate candidate = IntentCandidateCatalog.find(primary);
            if (candidate != null) {
                Set<String> skills = new LinkedHashSet<>();
                addSkill(skills, candidate);
                for (String relatedId : intent.related()) {
                    addSkill(skills, IntentCandidateCatalog.find(relatedId));
                }
                ctx.setActiveSkills(skills);
                ctx.setToolFallback(false);
                ctx.setRoute("recognition");
                metrics.recordRoute("recognition");
                for (String skill : skills) {
                    metrics.recordSkillActivated(skill);
                }
                log.info("[IntentGate] route=recognition intent={} related={} emotion={} skills={} degraded={}",
                        primary, intent.related(), emotion, skills, outcome.degraded());
                return Optional.empty();
            }
        }

        // 3) unknown / 意图路降级 → 全量工具（现状）
        fallback(ctx, outcome.intentDegraded() ? "intent_degraded" : "unknown");
        return Optional.empty();
    }

    private void addSkill(Set<String> skills, IntentCandidate candidate) {
        if (candidate == null || candidate.skill() == null) {
            return;
        }
        if (skillCatalog.get(candidate.skill()) == null) {
            log.warn("[IntentGate] 候选 {} 引用的 skill 不存在: {}", candidate.id(), candidate.skill());
            return;
        }
        skills.add(candidate.skill());
    }

    private void fallback(TurnContext ctx, String reason) {
        ctx.setActiveSkills(Set.of());
        ctx.setToolFallback(true);
        ctx.setRoute("fallback");
        metrics.recordRoute("fallback");
        log.info("[IntentGate] route=fallback reason={} intent={} session={}",
                reason, ctx.getIntent(), ctx.getSessionId());
    }

    /** 最近 1~2 轮对话（user / ai 文本），给意图与澄清两路做指代消解用；读不到就空 */
    private String recentContext(TurnContext ctx) {
        try {
            List<ChatMessageEntity> rows = chatMessageMapper.selectRecent(
                    ctx.getUserId(), ctx.getSessionId(), RECENT_MESSAGE_LIMIT);
            List<String> lines = new ArrayList<>();
            for (int i = rows.size() - 1; i >= 0; i--) {
                ChatMessageEntity row = rows.get(i);
                String role = row.getRole() == null ? "" : row.getRole().toLowerCase();
                if (!"user".equals(role) && !"ai".equals(role)) {
                    continue;
                }
                String content = row.getContent() == null ? "" : row.getContent().strip();
                if (content.isEmpty() || TurnBuffer.TOOL_CALL_PLACEHOLDER.equals(content)) {
                    continue;
                }
                if (content.length() > CONTEXT_MESSAGE_MAX_CHARS) {
                    content = content.substring(0, CONTEXT_MESSAGE_MAX_CHARS) + "…";
                }
                lines.add(("user".equals(role) ? "用户：" : "助手：") + content);
            }
            return String.join("\n", lines);
        } catch (Exception e) {
            log.debug("[IntentGate] 读取最近对话失败，按无上下文识别: {}", e.toString());
            return "";
        }
    }
}
