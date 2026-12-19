package com.shanyangcode.infintechatagent.rag.hybrid;

import com.shanyangcode.infintechatagent.Monitor.RagMetricsCollector;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.ContentMetadata;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.rag.query.Query;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class HybridContentRetrieverTest {

    private ContentRetriever denseRetriever;
    private KeywordSearcher keywordSearcher;
    private SimpleMeterRegistry meterRegistry;
    private RagMetricsCollector metrics;
    private HybridContentRetriever retriever;

    @BeforeEach
    void setUp() {
        denseRetriever = mock(ContentRetriever.class);
        keywordSearcher = new KeywordSearcher();
        meterRegistry = new SimpleMeterRegistry();
        metrics = new RagMetricsCollector();
        ReflectionTestUtils.setField(metrics, "meterRegistry", meterRegistry);
        retriever = new HybridContentRetriever(denseRetriever, keywordSearcher, metrics, null);
    }

    private static Content denseContent(String id, String fileName, double score) {
        TextSegment segment = TextSegment.from(fileName + "\n片段正文", Metadata.from("file_name", fileName));
        return Content.from(segment, Map.of(ContentMetadata.SCORE, score, ContentMetadata.EMBEDDING_ID, id));
    }

    @Test
    @DisplayName("两路皆空返回空列表，并记 miss/empty 指标")
    void bothEmptyReturnsEmpty() {
        when(denseRetriever.retrieve(any())).thenReturn(List.of());
        List<Content> result = retriever.retrieve(Query.from("不存在的问题"));
        assertTrue(result.isEmpty());
        assertTrue(meterRegistry.find("rag_retrieval_route_total").tag("route", "empty").counter() != null);
        assertTrue(meterRegistry.find("rag_retrieval_miss_total").counter() != null);
    }

    @Test
    @DisplayName("仅关键词命中：返回该条且不带语义相似度")
    void keywordOnlyReturnsKeywordContent() {
        when(denseRetriever.retrieve(any())).thenReturn(List.of());
        keywordSearcher.index("v-1", "02-政策/退货运费.md\n质量问题退货运费由平台承担", "02-政策/退货运费.md");

        List<Content> result = retriever.retrieve(Query.from("质量问题退货运费谁承担"));
        assertEquals(1, result.size());
        assertEquals("02-政策/退货运费.md", result.get(0).textSegment().metadata().getString("file_name"));
        assertNull(result.get(0).metadata().get(ContentMetadata.SCORE), "关键词命中不伪造相似度");
        assertTrue(result.get(0).textSegment().text().contains("退货运费"));
        assertTrue(meterRegistry.find("rag_retrieval_route_total").tag("route", "keyword").counter().count() >= 1);
    }

    @Test
    @DisplayName("两路都命中：保留语义相似度，融合后不超过 3 条")
    void mixedRoutesFusedAndCapped() {
        when(denseRetriever.retrieve(any())).thenReturn(List.of(
                denseContent("v-1", "d1.md", 0.91),
                denseContent("v-2", "d2.md", 0.85),
                denseContent("v-3", "d3.md", 0.80),
                denseContent("v-4", "d4.md", 0.75)));
        keywordSearcher.index("v-2", "d2.md\n退货运费规则", "d2.md");
        keywordSearcher.index("v-5", "d5.md\n退货运费补充", "d5.md");

        List<Content> result = retriever.retrieve(Query.from("退货运费"));
        assertTrue(result.size() <= HybridContentRetriever.FINAL_TOP_N);
        Content first = result.get(0);
        assertEquals("d2.md", first.textSegment().metadata().getString("file_name"), "两路都命中的 v-2 应排最前");
        assertEquals(0.85, ((Number) first.metadata().get(ContentMetadata.SCORE)).doubleValue(), 1e-9);
        assertFalse(result.stream().anyMatch(c -> c.textSegment().metadata().getString("file_name").equals("d4.md")));
        assertTrue(meterRegistry.find("rag_retrieval_route_total").tag("route", "both").counter().count() >= 1);
    }

    @Test
    @DisplayName("语义路异常时降级为仅关键词路")
    void denseFailureFallsBackToKeyword() {
        when(denseRetriever.retrieve(any())).thenThrow(new RuntimeException("embedding down"));
        keywordSearcher.index("v-1", "02-政策/退货运费.md\n质量问题退货运费由平台承担", "02-政策/退货运费.md");
        List<Content> result = retriever.retrieve(Query.from("退货运费"));
        assertEquals(1, result.size());
    }
}
