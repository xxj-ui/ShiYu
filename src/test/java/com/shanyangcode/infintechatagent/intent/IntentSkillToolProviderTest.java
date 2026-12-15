package com.shanyangcode.infintechatagent.intent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shanyangcode.infintechatagent.memory.TurnContext;
import com.shanyangcode.infintechatagent.memory.env.ClientEnv;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.service.tool.ToolExecutor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.FileSystemResource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 工具裁剪（设计 §5.4）：按 activeSkills 给「通用 + skill.tools」，fallback 给全量，启动期校验 */
class IntentSkillToolProviderTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static ToolSpecification spec(String name) {
        return ToolSpecification.builder().name(name).description("stub").build();
    }

    private static ToolExecutor exec() {
        return (request, memoryId) -> "ok";
    }

    private static Map<ToolSpecification, ToolExecutor> localTools(String... names) {
        Map<ToolSpecification, ToolExecutor> map = new LinkedHashMap<>();
        for (String name : names) {
            map.put(spec(name), exec());
        }
        return map;
    }

    /** 写一个临时 skill 包：skill.json + SKILL.md */
    private static void skill(Path root, String name, List<String> tools) throws Exception {
        Path dir = root.resolve(name);
        Files.createDirectories(dir);
        String json = "{\"name\":\"" + name + "\",\"version\":\"1.0.0\",\"description\":\"演示技能 " + name
                + "\",\"tools\":[" + String.join(",", tools.stream().map(t -> "\"" + t + "\"").toList()) + "]}";
        Files.writeString(dir.resolve("skill.json"), json, StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("SKILL.md"), "# " + name + "\n- 演示", StandardCharsets.UTF_8);
    }

    private static SkillCatalog catalog(Path root) {
        try {
            return new SkillCatalog(MAPPER,
                    new FileSystemResource(root.resolve("order/skill.json")),
                    new FileSystemResource(root.resolve("goods/skill.json")),
                    new FileSystemResource(root.resolve("ticket/skill.json")));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static SkillCatalog fullCatalog(Path root) throws Exception {
        skill(root, "order", List.of("listMyOrders", "getOrder"));
        skill(root, "goods", List.of("queryProduct"));
        skill(root, "ticket", List.of("createTicket", "queryTicket"));
        return catalog(root);
    }

    private static final String[] ALL_TOOLS = {
            "retrieve", "saveProfile", "listMyOrders", "getOrder", "queryProduct", "createTicket", "queryTicket"};

    private static IntentSkillToolProvider provider(SkillCatalog skills, String... extra) {
        java.util.List<String> tools = new java.util.ArrayList<>(java.util.Arrays.asList(ALL_TOOLS));
        tools.addAll(java.util.Arrays.asList(extra));
        return new IntentSkillToolProvider(localTools(tools.toArray(String[]::new)), null, skills);
    }

    private static TurnContext ctx() {
        return new TurnContext(1L, 100L, ClientEnv.defaults(), 0, 1, System.currentTimeMillis());
    }

    @Test
    @DisplayName("activeSkills=order → 只给通用 + order 工具")
    void filtersByActiveSkill(@TempDir Path dir) throws Exception {
        SkillCatalog skills = fullCatalog(dir);
        IntentSkillToolProvider p = provider(skills);
        TurnContext ctx = ctx();
        ctx.setActiveSkills(Set.of("order"));

        Set<String> allowed = p.allowedLocalTools(ctx);

        assertTrue(allowed.containsAll(Set.of("retrieve", "saveProfile", "listMyOrders", "getOrder")));
        assertFalse(allowed.contains("createTicket"));
        assertFalse(allowed.contains("queryProduct"));
    }

    @Test
    @DisplayName("没有激活 skill（policy/chat 候选）→ 只给通用工具")
    void generalOnlyWhenNoSkill(@TempDir Path dir) throws Exception {
        SkillCatalog skills = fullCatalog(dir);
        IntentSkillToolProvider p = provider(skills);

        Set<String> allowed = p.allowedLocalTools(ctx());

        assertEquals(Set.of("retrieve", "saveProfile"), allowed);
    }

    @Test
    @DisplayName("toolFallback=true（识别失败 / unknown / 关闭识别）→ 全量工具（现状）")
    void fallbackGivesAllTools(@TempDir Path dir) throws Exception {
        SkillCatalog skills = fullCatalog(dir);
        IntentSkillToolProvider p = provider(skills);
        TurnContext ctx = ctx();
        ctx.setToolFallback(true);

        Set<String> allowed = p.allowedLocalTools(ctx);

        assertEquals(Set.of(ALL_TOOLS), allowed);
    }

    @Test
    @DisplayName("无轮上下文（其它调用方 / 单测）→ 全量工具")
    void noContextGivesAllTools(@TempDir Path dir) throws Exception {
        SkillCatalog skills = fullCatalog(dir);
        IntentSkillToolProvider p = provider(skills);

        assertEquals(Set.of(ALL_TOOLS), p.allowedLocalTools(null));
    }

    @Test
    @DisplayName("启动期校验：本地工具没有归属（既非通用也未被 skill 声明）→ 失败")
    void unclassifiedToolFailsFast(@TempDir Path dir) throws Exception {
        SkillCatalog skills = fullCatalog(dir);

        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> provider(skills, "mysteryTool"));
        assertTrue(e.getMessage().contains("mysteryTool"));
    }

    @Test
    @DisplayName("启动期校验：skill 引用了不存在的工具 → 失败")
    void unknownSkillToolFailsFast(@TempDir Path dir) throws Exception {
        skill(dir, "order", List.of("noSuchTool"));
        skill(dir, "goods", List.of("queryProduct"));
        skill(dir, "ticket", List.of("createTicket", "queryTicket"));
        SkillCatalog skills = catalog(dir);

        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> provider(skills));
        assertTrue(e.getMessage().contains("noSuchTool"));
    }

    @Test
    @DisplayName("启动期校验：候选表引用的 skill 缺失 → 失败")
    void missingSkillForCandidateFailsFast(@TempDir Path dir) throws Exception {
        skill(dir, "order", List.of("retrieve"));
        // 只有 order，缺 goods / ticket
        SkillCatalog skills = new SkillCatalog(MAPPER,
                new FileSystemResource(dir.resolve("order/skill.json")));

        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> new IntentSkillToolProvider(localTools("retrieve"), null, skills));
        assertTrue(e.getMessage().contains("goods"));
    }
}
