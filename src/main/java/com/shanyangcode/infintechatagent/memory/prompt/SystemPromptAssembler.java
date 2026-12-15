package com.shanyangcode.infintechatagent.memory.prompt;

import com.shanyangcode.infintechatagent.intent.SkillCatalog;
import com.shanyangcode.infintechatagent.memory.TurnContext;
import com.shanyangcode.infintechatagent.memory.TurnContextHolder;
import com.shanyangcode.infintechatagent.persist.service.ProfileService;
import com.shanyangcode.infintechatagent.persist.service.SessionSummaryService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * 系统提示词组装：固定 base + 用户档案段 + 本会话提要段。
 *
 * <p>为什么从 {@code @SystemMessage(fromResource=...)} 改到这里：注解在构建期就把内容定死了，
 * 而档案与提要都是每轮可能变化的内容。LangChain4j 1.1.0 的 builder 提供
 * {@code systemMessageProvider(Function<Object,String>)}，入参是 memoryId，正好能按会话取摘要。
 *
 * <p>只打印三段长度、不打印正文：system 里可能含用户个人信息。
 */
@Component
@Slf4j
public class SystemPromptAssembler {

    private static final String BASE_RESOURCE = "system-prompt/chat-bot.txt";

    private final ProfileService profileService;
    private final SessionSummaryService sessionSummaryService;
    private final SkillCatalog skillCatalog;
    private final String basePrompt;

    public SystemPromptAssembler(ProfileService profileService, SessionSummaryService sessionSummaryService,
                                 SkillCatalog skillCatalog) {
        this.profileService = profileService;
        this.sessionSummaryService = sessionSummaryService;
        this.skillCatalog = skillCatalog;
        this.basePrompt = loadBase();
    }

    /**
     * @param memoryId LangChain4j 传入的记忆标识，格式 {@code userId:sessionId}
     */
    public String assemble(Object memoryId) {
        Long userId = null;
        Long sessionId = null;
        if (memoryId != null) {
            String[] parts = String.valueOf(memoryId).split(":", 2);
            if (parts.length == 2) {
                userId = parseLong(parts[0]);
                sessionId = parseLong(parts[1]);
            }
        }

        String profile = profileService.forPrompt(userId);
        String summary = sessionSummaryService.forPrompt(userId, sessionId);

        StringBuilder sb = new StringBuilder(basePrompt);
        if (!profile.isBlank()) {
            sb.append("\n\n").append(profile.strip());
        }
        if (!summary.isBlank()) {
            sb.append("\n\n[本会话提要]\n").append(summary.strip());
        }
        appendIntentSections(sb, memoryId);
        log.debug("system prompt base={} profile={} summary={}",
                basePrompt.length(), profile.length(), summary.length());
        return sb.toString();
    }

    /**
     * 本轮技能与情绪段（设计 §5.6）：只在有激活技能 / 情绪为 ANGRY 时追加，其余情况提示词与现状完全一致。
     */
    private void appendIntentSections(StringBuilder sb, Object memoryId) {
        if (memoryId == null) {
            return;
        }
        TurnContext ctx = TurnContextHolder.get(String.valueOf(memoryId));
        if (ctx == null) {
            return;
        }
        for (String skillName : ctx.getActiveSkills()) {
            SkillCatalog.Skill skill = skillCatalog.get(skillName);
            if (skill == null) {
                continue;
            }
            sb.append("\n\n【本轮技能：").append(skill.name()).append("】\n").append(skill.instructions().strip());
        }
        if (ctx.isUrgent()) {
            sb.append("\n\n【用户情绪：ANGRY】\n")
                    .append("用户情绪激动：先安抚再解决；如需建单，priority 用 URGENT（表示需要人工介入）。");
        }
    }

    /** 便于单测直接构造（不依赖 Spring 与数据库） */
    public static String compose(String base, String profile, String summary) {
        StringBuilder sb = new StringBuilder(base == null ? "" : base);
        if (profile != null && !profile.isBlank()) {
            sb.append("\n\n").append(profile.strip());
        }
        if (summary != null && !summary.isBlank()) {
            sb.append("\n\n[本会话提要]\n").append(summary.strip());
        }
        return sb.toString();
    }

    private static Long parseLong(String value) {
        try {
            return Long.valueOf(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String loadBase() {
        try (InputStream in = new ClassPathResource(BASE_RESOURCE).getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("读取系统提示词资源失败: " + BASE_RESOURCE, e);
        }
    }
}
