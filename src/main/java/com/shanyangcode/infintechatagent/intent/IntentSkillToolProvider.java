package com.shanyangcode.infintechatagent.intent;

import com.shanyangcode.infintechatagent.intent.model.IntentCandidate;
import com.shanyangcode.infintechatagent.memory.TurnContext;
import com.shanyangcode.infintechatagent.memory.TurnContextHolder;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.langchain4j.service.tool.ToolProvider;
import dev.langchain4j.service.tool.ToolProviderRequest;
import dev.langchain4j.service.tool.ToolProviderResult;
import lombok.extern.slf4j.Slf4j;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * 按本轮激活的 skill 裁剪本地工具（设计 §5.4）。
 *
 * <p>通用工具始终暴露；skill 工具只在对应 skill 被激活时出现（不在 toolSpecifications 里，
 * executor 表里也没有 → 模型调不到）；识别失败 / unknown / 关闭识别时给全量（现状行为）。
 * MCP 工具由下层 provider 原样给（不参与裁剪）。
 *
 * <p>为什么用 {@link ToolProvider}：langchain4j 1.1.0 的 {@code ToolService.createContext}
 * 在一次 chat() 调用开头调一次它，正好可以按 TurnContext 的 activeSkills 给出本轮工具集，
 * 不需要重建 AiServices。
 */
@Slf4j
public class IntentSkillToolProvider implements ToolProvider {

    /** 始终暴露的本地工具（不进 skill 声明）。改这里要同步 resources/skills 与候选表。 */
    public static final Set<String> GENERAL_TOOLS = Set.of(
            "retrieve", "sendEmail", "saveProfile", "deleteProfile", "listProfile");

    private final Map<String, ToolSpecification> specByName = new LinkedHashMap<>();
    private final Map<String, ToolExecutor> executorByName = new LinkedHashMap<>();
    private final ToolProvider mcpProvider;
    private final SkillCatalog skills;
    private final Set<String> skillToolNames = new LinkedHashSet<>();

    public IntentSkillToolProvider(Map<ToolSpecification, ToolExecutor> localTools,
                                   ToolProvider mcpProvider, SkillCatalog skills) {
        this.mcpProvider = mcpProvider;
        this.skills = skills;
        for (Map.Entry<ToolSpecification, ToolExecutor> entry : localTools.entrySet()) {
            specByName.put(entry.getKey().name(), entry.getKey());
            executorByName.put(entry.getKey().name(), entry.getValue());
        }
        validate();
    }

    /**
     * 启动期校验（设计 §5.5）：skill 引用的工具必须存在；本地工具必须归到通用或某个 skill；
     * 候选表引用的 skill 必须存在。失败即启动失败。
     */
    private void validate() {
        for (SkillCatalog.Skill skill : skills.all()) {
            for (String tool : skill.tools()) {
                if (!specByName.containsKey(tool)) {
                    throw new IllegalStateException(
                            "skill " + skill.name() + " 引用了不存在的工具: " + tool);
                }
                skillToolNames.add(tool);
            }
        }
        for (String tool : specByName.keySet()) {
            if (!GENERAL_TOOLS.contains(tool) && !skillToolNames.contains(tool)) {
                throw new IllegalStateException(
                        "本地工具 " + tool + " 既不是通用工具也没有被任何 skill 声明");
            }
        }
        for (IntentCandidate candidate : IntentCandidateCatalog.all()) {
            if (candidate.skill() != null && skills.get(candidate.skill()) == null) {
                throw new IllegalStateException(
                        "候选 " + candidate.id() + " 引用了不存在的 skill: " + candidate.skill());
            }
        }
    }

    @Override
    public ToolProviderResult provideTools(ToolProviderRequest request) {
        TurnContext ctx = resolve(request == null ? null : request.chatMemoryId());
        Map<ToolSpecification, ToolExecutor> out = new LinkedHashMap<>();
        for (String name : allowedLocalTools(ctx)) {
            out.put(specByName.get(name), executorByName.get(name));
        }
        if (mcpProvider != null) {
            ToolProviderResult mcp = mcpProvider.provideTools(request);
            if (mcp != null && mcp.tools() != null && !mcp.tools().isEmpty()) {
                out.putAll(mcp.tools());
            }
        }
        return new ToolProviderResult(out);
    }

    /** 包可见便于单测：本轮允许的本地工具名 */
    Set<String> allowedLocalTools(TurnContext ctx) {
        if (ctx == null || ctx.isToolFallback()) {
            return new LinkedHashSet<>(specByName.keySet());   // 全量（现状）
        }
        Set<String> allowed = new LinkedHashSet<>();
        for (String name : specByName.keySet()) {
            if (GENERAL_TOOLS.contains(name)) {
                allowed.add(name);
            }
        }
        for (String skillName : ctx.getActiveSkills()) {
            SkillCatalog.Skill skill = skills.get(skillName);
            if (skill != null) {
                allowed.addAll(skill.tools());
            }
        }
        allowed.retainAll(specByName.keySet());
        return allowed;
    }

    private TurnContext resolve(Object memoryId) {
        if (memoryId == null) {
            return null;
        }
        TurnContext ctx = TurnContextHolder.get(String.valueOf(memoryId));
        if (ctx == null) {
            log.debug("[IntentSkillToolProvider] 找不到轮上下文 memoryId={}", memoryId);
        }
        return ctx;
    }
}
