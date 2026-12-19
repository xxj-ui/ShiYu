package com.shanyangcode.infintechatagent.config;

import com.shanyangcode.infintechatagent.rag.SentenceAggregationSplitter;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.rag.content.retriever.EmbeddingStoreContentRetriever;
import dev.langchain4j.store.embedding.EmbeddingStore;
import dev.langchain4j.store.embedding.EmbeddingStoreIngestor;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * RAG 装配（openspec: add-hybrid-rag）。
 *
 * <p>切块器为 {@link SentenceAggregationSplitter}(500/100/80)；检索为
 * {@link HybridContentRetriever}：语义路 maxResults=20 / minScore=0.70 + 关键词路 top20 → RRF(k=60) 取 3。
 * 精排（qwen3-rerank）已整体移除，检索不再依赖 DASHSCOPE_API_KEY。
 */
@Configuration
@Slf4j
@SuppressWarnings({"all"})
public class RagConfig {

    @Resource
    private EmbeddingModel embeddingModel;

    @Resource
    private EmbeddingStore<TextSegment> embeddingStore;

    @Value("${rag.docs-path}")
    private String docsPath;

    @Bean
    public SentenceAggregationSplitter documentSplitter() {
        log.info("🔧 创建句子聚合切块器 - size:500, overlap:100, minSize:80");
        return new SentenceAggregationSplitter(500, 100, 80);
    }

    @Bean
    public EmbeddingStoreIngestor embeddingStoreIngestor(SentenceAggregationSplitter splitter) {
        return EmbeddingStoreIngestor.builder()
                .documentSplitter(splitter)
                .textSegmentTransformer(textSegment -> TextSegment.from(
                        textSegment.metadata().getString("file_name") + "\n" + textSegment.text(),
                        textSegment.metadata()
                ))
                .embeddingModel(embeddingModel)
                .embeddingStore(embeddingStore)
                .build();
    }

    @Bean
    public ContentRetriever contentRetriever() {
        // add-hybrid-rag 评测结论（2026-12-19）：hybrid 与纯向量基线 Recall@3 持平（均 100%）、
        // 无答案拒答率均 0% → 按 design D1 / tasks 4.4 回退：只装配稠密路（Top3，保持原对外行为）。
        // 混合检索实现保留在 rag/hybrid/（KeywordTokenizer / KeywordSearcher / RrfFusion / HybridContentRetriever），默认不装配。
        log.info("🚀 [RAG配置] 初始化稠密检索 ContentRetriever（按 D1 回退，maxResults=3, minScore=0.70，无 rerank）");
        return EmbeddingStoreContentRetriever.builder()
                .embeddingStore(embeddingStore)
                .embeddingModel(embeddingModel)
                .maxResults(3)
                .minScore(0.70)
                .build();
    }
}
