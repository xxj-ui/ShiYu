package com.shanyangcode.infintechatagent.rag.hybrid;

import com.shanyangcode.infintechatagent.Monitor.AgentTracing;
import com.shanyangcode.infintechatagent.Monitor.MonitorContext;
import com.shanyangcode.infintechatagent.Monitor.MonitorContextHolder;
import com.shanyangcode.infintechatagent.Monitor.ObservabilityLogger;
import com.shanyangcode.infintechatagent.Monitor.RagMetricsCollector;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.ContentMetadata;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.rag.query.Query;
import io.micrometer.tracing.Span;
import lombok.extern.slf4j.Slf4j;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 混合检索（openspec: add-hybrid-rag D3）：语义路（EmbeddingStoreContentRetriever，maxResults=20,
 * minScore=0.70）与关键词路（KeywordSearcher top20）各召回 20 条 → RRF（k=60）融合取 3 条。
 *
 * <p>两路皆空才返回空（未查到）；只命中语义路时保留原相似度，仅关键词命中时来源标记为「关键词」。
 */
@Slf4j
public class HybridContentRetriever implements ContentRetriever {

    public static final int KEYWORD_TOP_K = 20;
    public static final int RRF_K = 60;
    public static final int FINAL_TOP_N = 3;

    private final ContentRetriever denseRetriever;
    private final KeywordSearcher keywordSearcher;
    private final RagMetricsCollector ragMetricsCollector;
    private final ObservabilityLogger observabilityLogger;

    public HybridContentRetriever(ContentRetriever denseRetriever,
                                  KeywordSearcher keywordSearcher,
                                  RagMetricsCollector ragMetricsCollector,
                                  ObservabilityLogger observabilityLogger) {
        this.denseRetriever = denseRetriever;
        this.keywordSearcher = keywordSearcher;
        this.ragMetricsCollector = ragMetricsCollector;
        this.observabilityLogger = observabilityLogger;
    }

    @Override
    public List<Content> retrieve(Query query) {
        Instant startTime = Instant.now();
        MonitorContext context = MonitorContextHolder.getContext();
        String userId = context != null && context.getUserId() != null ? context.getUserId().toString() : "unknown";
        String sessionId = context != null && context.getSessionId() != null ? context.getSessionId().toString() : "unknown";

        if (query == null || query.text() == null || query.text().isBlank()) {
            log.warn("⚠️ [RAG检索] 查询语句为空，直接返回空结果");
            if (ragMetricsCollector != null) {
                ragMetricsCollector.recordMiss(userId, sessionId);
                ragMetricsCollector.recordRoute("empty");
            }
            return List.of();
        }
        String queryText = query.text();
        if (observabilityLogger != null) {
            observabilityLogger.logRequest("RAG_RETRIEVAL", "query",
                    queryText.substring(0, Math.min(50, queryText.length())));
        }

        // 1) 语义路
        List<Content> denseContents = List.of();
        Span searchSpan = AgentTracing.start("rag.vector_search");
        try {
            List<Content> raw = denseRetriever.retrieve(query);
            if (raw != null) {
                denseContents = raw;
            }
            searchSpan.tag("candidates", String.valueOf(denseContents.size()));
        } catch (Exception e) {
            searchSpan.error(e);
            log.error("⚠️ [RAG降级] 语义检索失败，仅使用关键词路", e);
        } finally {
            searchSpan.end();
        }

        Map<String, Content> denseById = new LinkedHashMap<>();
        List<String> denseIds = new ArrayList<>();
        int denseIndex = 0;
        for (Content content : denseContents) {
            String id = denseId(content, denseIndex++);
            if (id != null && denseById.putIfAbsent(id, content) == null) {
                denseIds.add(id);
            }
        }

        // 2) 关键词路
        List<KeywordSearcher.Hit> keywordHits = List.of();
        Span keywordSpan = AgentTracing.start("rag.keyword_search");
        try {
            if (keywordSearcher != null) {
                keywordHits = keywordSearcher.search(queryText, KEYWORD_TOP_K);
            }
            keywordSpan.tag("candidates", String.valueOf(keywordHits.size()));
        } catch (Exception e) {
            keywordSpan.error(e);
            log.warn("⚠️ [RAG降级] 关键词检索失败，仅使用语义路: {}", e.toString());
        } finally {
            keywordSpan.end();
        }

        Map<String, Content> keywordById = new LinkedHashMap<>();
        List<String> keywordIds = new ArrayList<>();
        for (KeywordSearcher.Hit hit : keywordHits) {
            if (hit.vectorId() != null && keywordById.putIfAbsent(hit.vectorId(), toContent(hit)) == null) {
                keywordIds.add(hit.vectorId());
            }
        }

        // 3) RRF 融合
        List<RrfFusion.Fused> fused = RrfFusion.fuse(List.of(
                new RrfFusion.Route("dense", denseIds),
                new RrfFusion.Route("keyword", keywordIds)), RRF_K, FINAL_TOP_N);

        String route;
        if (denseIds.isEmpty() && keywordIds.isEmpty()) {
            route = "empty";
        } else if (denseIds.isEmpty()) {
            route = "keyword";
        } else if (keywordIds.isEmpty()) {
            route = "dense";
        } else {
            route = "both";
        }
        log.info("[Rag] route={} dense={} keyword={} fused={}", route, denseIds.size(), keywordIds.size(), fused.size());
        if (ragMetricsCollector != null) {
            ragMetricsCollector.recordRoute(route);
        }

        if (fused.isEmpty()) {
            if (ragMetricsCollector != null) {
                ragMetricsCollector.recordMiss(userId, sessionId);
            }
            recordMetrics(startTime, userId, sessionId, 0);
            return List.of();
        }

        List<Content> results = new ArrayList<>(fused.size());
        for (RrfFusion.Fused f : fused) {
            Content content = denseById.get(f.id());
            if (content == null) {
                content = keywordById.get(f.id());
            }
            if (content != null) {
                results.add(content);
            }
        }
        if (ragMetricsCollector != null) {
            ragMetricsCollector.recordHit(userId, sessionId);
        }
        recordMetrics(startTime, userId, sessionId, results.size());
        return results;
    }

    private static String denseId(Content content, int fallbackIndex) {
        if (content != null && content.metadata() != null) {
            Object id = content.metadata().get(ContentMetadata.EMBEDDING_ID);
            if (id != null) {
                return String.valueOf(id);
            }
        }
        // 没有 embeddingId（理论上不会是 dense 结果）：退化为按文本散列，保证同一片段在两路中能对齐
        String text = content != null && content.textSegment() != null ? content.textSegment().text() : null;
        return "dense-" + (text == null ? fallbackIndex : Integer.toHexString(text.hashCode()));
    }

    private static Content toContent(KeywordSearcher.Hit hit) {
        String fileName = hit.fileName();
        TextSegment segment = TextSegment.from(hit.text(), Metadata.from("file_name", fileName));
        // 关键词命中不伪造语义相似度：不带 SCORE，后续格式化显示「关键词」
        return Content.from(segment, Map.of());
    }

    private void recordMetrics(Instant startTime, String userId, String sessionId, int resultCount) {
        Duration duration = Duration.between(startTime, Instant.now());
        if (ragMetricsCollector != null) {
            ragMetricsCollector.recordRetrievalTime(userId, sessionId, duration);
        }
        if (observabilityLogger != null) {
            observabilityLogger.logSuccess("RAG_RETRIEVAL", duration.toMillis(), "result_count", resultCount);
        }
    }
}
