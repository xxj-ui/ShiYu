package com.shanyangcode.infintechatagent.config;


import com.shanyangcode.infintechatagent.Monitor.ObservabilityLogger;
import com.shanyangcode.infintechatagent.Monitor.RagMetricsCollector;
import com.shanyangcode.infintechatagent.rag.QwenRerankClient;
import com.shanyangcode.infintechatagent.rag.RecursiveDocumentSplitter;
import com.shanyangcode.infintechatagent.rag.ReRankingContentRetriever;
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

@Configuration
@Slf4j
@SuppressWarnings({"all"})
public class RagConfig {


    @Resource
    private EmbeddingModel embeddingModel;

    @Resource
    private EmbeddingStore<TextSegment> embeddingStore;

    @Resource
    private QwenRerankClient rerankClient;

    @Resource
    private RagMetricsCollector ragMetricsCollector;

    @Resource
    private ObservabilityLogger observabilityLogger;

    @Value("${rag.docs-path}")
    private String docsPath;

    @Bean
    public RecursiveDocumentSplitter recursiveDocumentSplitter() {
        log.info("🔧 创建递归文档分割器 - maxChunkSize:800, chunkOverlap:200");
        return new RecursiveDocumentSplitter(800, 200);
    }

    @Bean
    public EmbeddingStoreIngestor embeddingStoreIngestor(RecursiveDocumentSplitter splitter) {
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
        log.info("🚀 [RAG配置] 初始化ContentRetriever");

        ContentRetriever baseRetriever = EmbeddingStoreContentRetriever.builder()
                .embeddingStore(embeddingStore)
                .embeddingModel(embeddingModel)
                .maxResults(10)  // 客服语料条数少：大口径召回只会带进无关片段
                .minScore(0.70)  // 客服场景宁可「未查到、引导人工」，也不要「查到不相关的政策」
                .build();

        log.info("✅ [RAG配置] 粗排配置: maxResults=10, minScore=0.70");

        ReRankingContentRetriever retriever = new ReRankingContentRetriever(
            baseRetriever,
            rerankClient,
            3,
            ragMetricsCollector,
            observabilityLogger
        );

        log.info("✅ [RAG配置] Rerank精排配置: finalTopN=3（查询预处理已移除：中文嵌入不需要停用词过滤）");
        log.info("🎯 [RAG配置] ContentRetriever初始化完成");

        return retriever;
    }
}