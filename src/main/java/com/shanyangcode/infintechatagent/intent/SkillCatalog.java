package com.shanyangcode.infintechatagent.intent;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 技能包目录（设计 §5.1）：{@code resources/skills/<name>/skill.json + SKILL.md}。
 *
 * <p>启动期严格校验（fail-fast）：name 合法且唯一、description 非空、tools 非空、SKILL.md 存在且 ≤16KB。
 */
@Component
@Slf4j
public class SkillCatalog {

    /**
     * @param name         skill 名（与候选表 / 识别的 skill 对应）
     * @param version      版本号
     * @param description  一句话描述
     * @param tools        该技能声明的工具名（须为已注册的 @Tool 方法名）
     * @param instructions SKILL.md 原文（注入系统提示词）
     */
    public record Skill(String name, String version, String description, List<String> tools, String instructions) {
    }

    record Metadata(String name, String version, String description, List<String> tools) {
    }

    private static final String PATTERN = "classpath*:skills/*/skill.json";
    private static final int MAX_INSTRUCTIONS_BYTES = 16 * 1024;
    private static final int MAX_DESCRIPTION_CHARS = 512;
    private static final int MAX_TOOLS = 32;

    private final Map<String, Skill> skills;

    @Autowired
    public SkillCatalog(ObjectMapper objectMapper) {
        this(objectMapper, resolveResources());
    }

    /** 包可见：单测用（可传任意 Resource 验证启动校验） */
    SkillCatalog(ObjectMapper objectMapper, Resource... resources) {
        Map<String, Skill> loaded = new TreeMap<>();
        for (Resource resource : resources) {
            Skill skill = read(objectMapper, resource);
            if (loaded.putIfAbsent(skill.name(), skill) != null) {
                throw new IllegalStateException("skill 名重复: " + skill.name());
            }
        }
        if (loaded.isEmpty()) {
            throw new IllegalStateException("没有找到任何 skill（" + PATTERN + "）");
        }
        this.skills = Collections.unmodifiableMap(loaded);
        log.info("=== Skill 已加载：{} ===", skills.keySet());
    }

    public Set<String> names() {
        return skills.keySet();
    }

    public Skill get(String name) {
        return skills.get(name);
    }

    public Collection<Skill> all() {
        return skills.values();
    }

    private static Resource[] resolveResources() {
        try {
            return new PathMatchingResourcePatternResolver().getResources(PATTERN);
        } catch (IOException e) {
            throw new IllegalStateException("扫描 skill 目录失败: " + PATTERN, e);
        }
    }

    private static Skill read(ObjectMapper mapper, Resource resource) {
        Metadata meta;
        try (InputStream in = resource.getInputStream()) {
            meta = mapper.readValue(in, Metadata.class);
        } catch (IOException e) {
            throw new IllegalStateException("读取 skill.json 失败: " + resource, e);
        }
        if (meta == null || meta.name() == null || !meta.name().matches("[a-z0-9][a-z0-9-]{0,31}")) {
            throw new IllegalStateException("skill.json 的 name 非法: " + resource);
        }
        if (meta.description() == null || meta.description().isBlank()
                || meta.description().length() > MAX_DESCRIPTION_CHARS) {
            throw new IllegalStateException("skill " + meta.name() + " 的 description 为空或过长");
        }
        if (meta.tools() == null || meta.tools().isEmpty() || meta.tools().size() > MAX_TOOLS) {
            throw new IllegalStateException("skill " + meta.name() + " 的 tools 为空或过多");
        }
        List<String> tools = new ArrayList<>();
        for (String tool : meta.tools()) {
            if (tool == null || tool.isBlank()) {
                throw new IllegalStateException("skill " + meta.name() + " 的 tools 含空值");
            }
            tools.add(tool.strip());
        }
        String instructions = readSkillMd(resource, meta.name());
        return new Skill(meta.name(), meta.version() == null ? "" : meta.version(),
                meta.description(), List.copyOf(tools), instructions);
    }

    private static String readSkillMd(Resource resource, String name) {
        try {
            Resource md = resource.createRelative("SKILL.md");
            if (!md.exists()) {
                throw new IllegalStateException("skill " + name + " 缺少 SKILL.md");
            }
            try (InputStream in = md.getInputStream()) {
                byte[] bytes = in.readAllBytes();
                if (bytes.length == 0) {
                    throw new IllegalStateException("skill " + name + " 的 SKILL.md 为空");
                }
                if (bytes.length > MAX_INSTRUCTIONS_BYTES) {
                    throw new IllegalStateException("skill " + name + " 的 SKILL.md 超过 16KB");
                }
                String text = new String(bytes, StandardCharsets.UTF_8).strip();
                if (text.isEmpty()) {
                    throw new IllegalStateException("skill " + name + " 的 SKILL.md 为空");
                }
                return text;
            }
        } catch (IOException e) {
            throw new IllegalStateException("读取 skill " + name + " 的 SKILL.md 失败", e);
        }
    }
}
