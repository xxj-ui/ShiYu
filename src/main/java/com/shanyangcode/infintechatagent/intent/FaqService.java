package com.shanyangcode.infintechatagent.intent;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * FAQ 精确快答的数据与查表（设计 §3）。
 *
 * <p>数据在 classpath {@code faq/faq.json}，启动时一次读入并归一化建索引；
 * 重复问法 / 空问法 / 空答案 / 空文件都直接启动失败（fail-fast），
 * 避免"看着有、实际查不到"。不建库表（设计 v1.2 起）。
 */
@Component
@Slf4j
public class FaqService {

    /** 一条 FAQ：同义问法列表 + 固定短答 */
    public record FaqEntry(String id, List<String> questions, String answer) {
    }

    private static final String FAQ_RESOURCE = "faq/faq.json";

    /** 归一化问法 → FAQ 条目 */
    private final Map<String, FaqEntry> index;

    @Autowired
    public FaqService(ObjectMapper objectMapper) {
        this(objectMapper, new ClassPathResource(FAQ_RESOURCE));
    }

    /** 包可见：单测用（可直接传 ByteArrayResource 验证重复问法等启动校验） */
    FaqService(ObjectMapper objectMapper, Resource resource) {
        this.index = load(objectMapper, resource);
        long distinct = index.values().stream().map(FaqEntry::id).distinct().count();
        log.info("=== FAQ 快答已加载：{} 条问法 / {} 条 FAQ ===", index.size(), distinct);
    }

    /**
     * 归一化后精确匹配：命中返回该条 FAQ，不命中返回 empty。
     */
    public Optional<FaqEntry> find(String prompt) {
        if (prompt == null || prompt.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(index.get(FaqNormalizer.normalize(prompt)));
    }

    private static Map<String, FaqEntry> load(ObjectMapper mapper, Resource resource) {
        if (!resource.exists()) {
            throw new IllegalStateException("FAQ 数据文件不存在: " + resource);
        }
        FaqEntry[] entries;
        try (InputStream in = resource.getInputStream()) {
            entries = mapper.readValue(in, FaqEntry[].class);
        } catch (IOException e) {
            throw new IllegalStateException("读取 FAQ 数据失败: " + resource, e);
        }
        if (entries == null || entries.length == 0) {
            throw new IllegalStateException("FAQ 数据为空：至少要有一条");
        }
        Map<String, FaqEntry> map = new LinkedHashMap<>();
        for (FaqEntry entry : entries) {
            if (entry == null) {
                throw new IllegalStateException("FAQ 数据里存在空条目");
            }
            if (entry.id() == null || entry.id().isBlank()) {
                throw new IllegalStateException("FAQ 缺 id");
            }
            if (entry.answer() == null || entry.answer().isBlank()) {
                throw new IllegalStateException("FAQ " + entry.id() + " 的 answer 为空");
            }
            if (entry.questions() == null || entry.questions().isEmpty()) {
                throw new IllegalStateException("FAQ " + entry.id() + " 的 questions 为空");
            }
            for (String question : entry.questions()) {
                String key = FaqNormalizer.normalize(question);
                if (key.isEmpty()) {
                    throw new IllegalStateException("FAQ " + entry.id() + " 有一条空问法");
                }
                FaqEntry previous = map.putIfAbsent(key, entry);
                if (previous != null) {
                    throw new IllegalStateException(
                            "FAQ 问法重复（归一化后）：\"" + question + "\" 同时出现在 "
                                    + previous.id() + " 与 " + entry.id());
                }
            }
        }
        return Collections.unmodifiableMap(map);
    }
}
