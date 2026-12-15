package com.shanyangcode.infintechatagent.intent;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.FileSystemResource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 技能包加载（设计 §5.1 / §5.5）：classpath 三个 skill 都装上，坏数据启动失败 */
class SkillCatalogTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    @DisplayName("classpath 的 order / goods / ticket 三个 skill 均加载，且带 SKILL.md 指导")
    void loadsClasspathSkills() {
        SkillCatalog catalog = new SkillCatalog(mapper);

        assertTrue(catalog.names().containsAll(java.util.Set.of("order", "goods", "ticket")));

        SkillCatalog.Skill order = catalog.get("order");
        assertNotNull(order);
        assertEquals(java.util.Set.of("listMyOrders", "getOrder"), new java.util.HashSet<>(order.tools()));
        assertTrue(order.instructions().contains("listMyOrders"));

        SkillCatalog.Skill ticket = catalog.get("ticket");
        assertTrue(new java.util.HashSet<>(ticket.tools()).containsAll(java.util.Set.of("createTicket", "queryTicket")));
        assertTrue(ticket.instructions().contains("createTicket"));
    }

    @Test
    @DisplayName("缺少 SKILL.md → 启动失败")
    void missingInstructionsFailsFast(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("skill.json"),
                "{\"name\":\"demo\",\"version\":\"1\",\"description\":\"演示\",\"tools\":[\"queryProduct\"]}",
                StandardCharsets.UTF_8);

        assertThrows(IllegalStateException.class,
                () -> new SkillCatalog(mapper, new FileSystemResource(dir.resolve("skill.json"))));
    }

    @Test
    @DisplayName("tools 为空 / name 非法 → 启动失败")
    void invalidMetadataFailsFast(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("SKILL.md"), "# demo", StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("skill.json"),
                "{\"name\":\"demo\",\"version\":\"1\",\"description\":\"演示\",\"tools\":[]}",
                StandardCharsets.UTF_8);

        assertThrows(IllegalStateException.class,
                () -> new SkillCatalog(mapper, new FileSystemResource(dir.resolve("skill.json"))));
    }

    @Test
    @DisplayName("tmp 目录里的合法 skill 能加载")
    void loadsValidTempSkill(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("SKILL.md"), "# 演示技能\n- 只做演示", StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("skill.json"),
                "{\"name\":\"demo\",\"version\":\"1.0.0\",\"description\":\"演示\",\"tools\":[\"queryProduct\"]}",
                StandardCharsets.UTF_8);

        SkillCatalog catalog = new SkillCatalog(mapper, new FileSystemResource(dir.resolve("skill.json")));

        assertEquals("demo", catalog.names().iterator().next());
        assertTrue(catalog.get("demo").instructions().contains("演示技能"));
    }
}
