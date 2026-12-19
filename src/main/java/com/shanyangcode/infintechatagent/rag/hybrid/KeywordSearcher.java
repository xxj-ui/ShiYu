package com.shanyangcode.infintechatagent.rag.hybrid;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 关键词路：内存倒排索引（openspec: add-hybrid-rag D2）。
 *
 * <p>索引结构：token → (vectorId → tf)；每个 vectorId 额外保存原文与来源文件名，命中的结果可直接还原成
 * 给模型的片段，不需要再查数据库。启动时从 {@code dp_embedding} 全量读取 (embedding_id, text, metadata)
 * 构建；{@code IncrementalDocIngestor} 增删改时同步维护。
 *
 * <p>打分：简版 BM25 的 tf × idf（idf = ln(1 + (N - df + 0.5)/(df + 0.5))）；门槛：查询至少命中一个实词词元。
 */
@Slf4j
@Component
public class KeywordSearcher {

    public record Hit(String vectorId, double score, String text, String fileName) {
    }

    private record StoredDoc(String id, String text, String fileName) {
    }

    /** token → (vectorId → tf) */
    private final Map<String, Map<String, Integer>> postings = new ConcurrentHashMap<>();
    /** vectorId → 原文/来源 */
    private final Map<String, StoredDoc> docs = new ConcurrentHashMap<>();
    /** vectorId → 该片段包含的 token 集合（删除时用） */
    private final Map<String, Set<String>> docTokens = new ConcurrentHashMap<>();

    @Value("${pgvector.host:127.0.0.1}")
    private String host;
    @Value("${pgvector.port:5432}")
    private int port;
    @Value("${pgvector.database:dp}")
    private String database;
    @Value("${pgvector.user:root}")
    private String user;
    @Value("${pgvector.password:}")
    private String password;
    @Value("${pgvector.table:dp_embedding}")
    private String table;

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @PostConstruct
    public void init() {
        try (Connection conn = DriverManager.getConnection(
                "jdbc:postgresql://" + host + ":" + port + "/" + database, user, password);
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT embedding_id, text, metadata FROM " + table)) {
            int count = 0;
            while (rs.next()) {
                String id = rs.getString("embedding_id");
                String text = rs.getString("text");
                String fileName = parseFileName(rs.getString("metadata"), text);
                index(id, text, fileName);
                count++;
            }
            log.info("=== 关键词索引构建完成: {} 个切片, {} 个词元 ===", count, postings.size());
        } catch (Exception e) {
            log.warn("⚠️ 关键词索引初始化失败（关键词路将为空，语义路不受影响）: {}", e.toString());
        }
    }

    /** 单条索引（新增/初始化用）；文件名取元数据或文本首行前缀 */
    public void index(String vectorId, String text, String fileName) {
        if (vectorId == null || text == null || text.isBlank()) {
            return;
        }
        remove(vectorId);
        List<String> tokens = KeywordTokenizer.tokenize(text);
        if (tokens.isEmpty()) {
            return;
        }
        Map<String, Integer> tf = new HashMap<>();
        for (String token : tokens) {
            tf.merge(token, 1, Integer::sum);
        }
        docs.put(vectorId, new StoredDoc(vectorId, text, fileName == null ? "未知文件" : fileName));
        docTokens.put(vectorId, Set.copyOf(tf.keySet()));
        for (Map.Entry<String, Integer> e : tf.entrySet()) {
            postings.computeIfAbsent(e.getKey(), k -> new ConcurrentHashMap<>()).put(vectorId, e.getValue());
        }
    }

    /** 单条索引（从 transformed 文本首行取文件名） */
    public void index(String vectorId, String text) {
        index(vectorId, text, fileNameOf(text));
    }

    public void remove(String vectorId) {
        if (vectorId == null) {
            return;
        }
        docs.remove(vectorId);
        Set<String> tokens = docTokens.remove(vectorId);
        if (tokens == null) {
            return;
        }
        for (String token : tokens) {
            Map<String, Integer> posting = postings.get(token);
            if (posting != null) {
                posting.remove(vectorId);
                if (posting.isEmpty()) {
                    postings.remove(token, posting);
                }
            }
        }
    }

    public int size() {
        return docs.size();
    }

    public List<Hit> search(String queryText, int topK) {
        if (queryText == null || queryText.isBlank() || topK <= 0) {
            return List.of();
        }
        List<String> queryTokens = KeywordTokenizer.tokenizeUnique(queryText);
        if (queryTokens.isEmpty()) {
            return List.of();
        }
        int n = docs.size();
        Map<String, Double> scores = new HashMap<>();
        for (String token : queryTokens) {
            Map<String, Integer> posting = postings.get(token);
            if (posting == null || posting.isEmpty()) {
                continue;
            }
            double idf = Math.log(1.0 + (n - posting.size() + 0.5) / (posting.size() + 0.5));
            for (Map.Entry<String, Integer> e : posting.entrySet()) {
                scores.merge(e.getKey(), e.getValue() * idf, Double::sum);
            }
        }
        if (scores.isEmpty()) {
            return List.of();
        }
        List<Hit> hits = new ArrayList<>(scores.size());
        for (Map.Entry<String, Double> e : scores.entrySet()) {
            StoredDoc doc = docs.get(e.getKey());
            if (doc != null) {
                hits.add(new Hit(doc.id(), e.getValue(), doc.text(), doc.fileName()));
            }
        }
        hits.sort(Comparator.comparingDouble(Hit::score).reversed().thenComparing(Hit::vectorId));
        return hits.size() > topK ? new ArrayList<>(hits.subList(0, topK)) : hits;
    }

    private static String parseFileName(String metadataJson, String text) {
        if (metadataJson != null && !metadataJson.isBlank()) {
            try {
                JsonNode node = MAPPER.readTree(metadataJson);
                JsonNode fn = node.get("file_name");
                if (fn != null && !fn.asText().isBlank()) {
                    return fn.asText();
                }
            } catch (Exception ignored) {
                // 元数据不是 JSON 时退回文本首行
            }
        }
        return fileNameOf(text);
    }

    /** transformed 文本格式为「file_name\nchunk」，首行即来源文件名 */
    private static String fileNameOf(String text) {
        if (text == null) {
            return "未知文件";
        }
        int idx = text.indexOf('\n');
        return idx > 0 ? text.substring(0, idx) : "未知文件";
    }
}
