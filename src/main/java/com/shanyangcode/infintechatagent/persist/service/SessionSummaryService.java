package com.shanyangcode.infintechatagent.persist.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shanyangcode.infintechatagent.config.MemoryProperties;
import com.shanyangcode.infintechatagent.memory.summary.SummaryPayload;
import com.shanyangcode.infintechatagent.memory.summary.SummaryPrompt;
import com.shanyangcode.infintechatagent.memory.summary.SummaryValidator;
import com.shanyangcode.infintechatagent.persist.dto.SummaryCandidate;
import com.shanyangcode.infintechatagent.persist.entity.ChatMessageEntity;
import com.shanyangcode.infintechatagent.persist.entity.ChatSessionEntity;
import com.shanyangcode.infintechatagent.persist.mapper.ChatMessageMapper;
import com.shanyangcode.infintechatagent.persist.mapper.ChatSessionMapper;
import dev.langchain4j.model.chat.ChatModel;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * 会话摘要：筛选候选、增量整合、校验、写回。
 *
 * <p>只由 {@code SessionSummaryJob} 调用，不在对话请求路径里跑 —— 摘要失败不能影响任何一轮回答。
 */
@Service
@Slf4j
public class SessionSummaryService {

    /** 注入 system 时的固定声明，避免模型把提要当成新信息 */
    public static final String DECLARATION =
            "以下是本会话早前内容的提要，可能与历史消息重复；两者不一致时以历史消息原文为准。";

    private final ChatSessionMapper chatSessionMapper;
    private final ChatMessageMapper chatMessageMapper;
    private final ChatModel summaryChatModel;
    private final MemoryProperties memoryProperties;
    private final ObjectMapper objectMapper;

    public SessionSummaryService(ChatSessionMapper chatSessionMapper,
                                 ChatMessageMapper chatMessageMapper,
                                 @Qualifier("summaryChatModel") ChatModel summaryChatModel,
                                 MemoryProperties memoryProperties,
                                 ObjectMapper objectMapper) {
        this.chatSessionMapper = chatSessionMapper;
        this.chatMessageMapper = chatMessageMapper;
        this.summaryChatModel = summaryChatModel;
        this.memoryProperties = memoryProperties;
        this.objectMapper = objectMapper;
    }

    /** 一轮扫描：回收卡死任务 → 捞候选 → 逐个处理。返回真正生成了摘要的会话数 */
    public int runBatch() {
        MemoryProperties.Summary config = memoryProperties.getSummary();

        int recovered = chatSessionMapper.recoverStuckSummaries(config.getStuckMinutes());
        if (recovered > 0) {
            log.warn("回收卡死的摘要任务 {} 个", recovered);
        }

        List<SummaryCandidate> candidates = chatSessionMapper.selectSummaryCandidates(
                config.getActiveDays(), config.getIdleMinutes(), config.getTurnsThreshold(), config.getBatchSize());

        int processed = 0;
        for (SummaryCandidate candidate : candidates) {
            if (processOne(candidate)) {
                processed++;
            }
        }
        if (!candidates.isEmpty()) {
            log.info("summary job scanned={} processed={} skipped={}",
                    candidates.size(), processed, candidates.size() - processed);
        }
        return processed;
    }

    /** 处理单个会话；返回是否真的写出了一份新摘要 */
    public boolean processOne(SummaryCandidate candidate) {
        if (candidate.pendingTurns() <= 0) {
            return false;
        }
        if (chatSessionMapper.claimSummary(candidate.getUserId(), candidate.getSessionId()) != 1) {
            // 没抢到：别的实例正在处理，或状态已不是 PENDING/FAILED
            return false;
        }

        MemoryProperties.Summary config = memoryProperties.getSummary();
        int afterTurn = candidate.getSummaryUpdatedTurn() == null ? 0 : candidate.getSummaryUpdatedTurn();
        int throughTurn = candidate.getCompletedTurn() == null ? 0 : candidate.getCompletedTurn();

        try {
            List<ChatMessageEntity> messages = chatMessageMapper.selectTurnRange(
                    candidate.getUserId(), candidate.getSessionId(), afterTurn, throughTurn);
            if (messages.isEmpty()) {
                log.warn("会话没有可摘要的消息，跳过 session={} turns={}~{}",
                        candidate.getSessionId(), afterTurn + 1, throughTurn);
                chatSessionMapper.failSummary(candidate.getUserId(), candidate.getSessionId(), config.getMaxAttempts());
                return false;
            }

            String existing = existingSummaryText(candidate.getUserId(), candidate.getSessionId());
            String prompt = SummaryPrompt.build(existing, messages);
            String raw = summaryChatModel.chat(prompt);

            // 旧提要可能引用了更早的轮次，所以允许 1..throughTurn 的全部轮号
            Set<Integer> allowedTurns = IntStream.rangeClosed(1, throughTurn).boxed().collect(Collectors.toSet());
            SummaryValidator.Result result = SummaryValidator.validate(raw, allowedTurns, config, objectMapper);
            if (!result.ok()) {
                log.warn("摘要校验未通过 session={} reason={}", candidate.getSessionId(), result.reason());
                chatSessionMapper.failSummary(candidate.getUserId(), candidate.getSessionId(), config.getMaxAttempts());
                return false;
            }

            chatSessionMapper.finishSummary(candidate.getUserId(), candidate.getSessionId(),
                    result.payload().toJson(objectMapper), throughTurn);
            log.info("summary ready session={} turns={}~{} revision={}",
                    candidate.getSessionId(), afterTurn + 1, throughTurn,
                    candidate.getSummaryRevision() == null ? 1 : candidate.getSummaryRevision() + 1);
            return true;
        } catch (Exception e) {
            log.warn("摘要生成失败 session={} err={}", candidate.getSessionId(), e.toString());
            try {
                chatSessionMapper.failSummary(candidate.getUserId(), candidate.getSessionId(), config.getMaxAttempts());
            } catch (Exception ignored) {
                log.warn("摘要失败计数写入也失败 session={}", candidate.getSessionId());
            }
            return false;
        }
    }

    /**
     * 注入系统提示词的提要段；没有摘要时返回空串（不出现空标题）。
     */
    public String forPrompt(Long userId, Long sessionId) {
        if (userId == null || sessionId == null) {
            return "";
        }
        try {
            ChatSessionEntity state = chatSessionMapper.selectSummaryState(userId, sessionId);
            if (state == null || state.getSummary() == null || state.getSummary().isBlank()) {
                return "";
            }
            SummaryPayload payload = SummaryPayload.parse(state.getSummary(), objectMapper);
            String body = payload != null
                    ? payload.toPromptText(memoryProperties.getSummary().getMaxChars())
                    : state.getSummary().trim();
            return DECLARATION + "\n" + body;
        } catch (Exception e) {
            log.warn("读取会话提要失败 session={} err={}", sessionId, e.toString());
            return "";
        }
    }

    private String existingSummaryText(Long userId, Long sessionId) {
        ChatSessionEntity state = chatSessionMapper.selectSummaryState(userId, sessionId);
        if (state == null || state.getSummary() == null || state.getSummary().isBlank()) {
            return null;
        }
        SummaryPayload payload = SummaryPayload.parse(state.getSummary(), objectMapper);
        return payload != null ? payload.toPromptText(Integer.MAX_VALUE) : state.getSummary();
    }
}
