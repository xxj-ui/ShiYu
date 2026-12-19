package com.shanyangcode.infintechatagent.job;

import com.shanyangcode.infintechatagent.rag.hybrid.KeywordSearcher;
import com.shanyangcode.infintechatagent.rag.incremental.IncrementalDocIngestor;
import com.shanyangcode.infintechatagent.rag.incremental.RagManifest;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.store.embedding.EmbeddingStore;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 首次启动时全量索引文档，并构建增量清单。
 * 非首次启动时跳过（由 RagAutoReloadJob 维持增量更新）。
 */
@Component
@Slf4j
public class RagDataLoader implements CommandLineRunner {

    @Resource
    private IncrementalDocIngestor incrementalDocIngestor;

    @Resource
    private RagManifest ragManifest;

    @Resource
    private EmbeddingStore<TextSegment> embeddingStore;

    @Resource
    private KeywordSearcher keywordSearcher;

    @Override
    public void run(String... args) {
        log.info("=== RAG文档加载启动 ===");
        if (ragManifest.exists()) {
            log.info("增量清单已存在，跳过首次全量加载（将由定时任务执行增量更新）");
            return;
        }
        // 索引规则升级（清单版本不一致 / 清单损坏）时先清理旧向量，避免新旧切片混检
        List<String> stale = ragManifest.consumeStaleVectorIds();
        if (!stale.isEmpty()) {
            try {
                embeddingStore.removeAll(stale);
                for (String id : stale) {
                    keywordSearcher.remove(id);
                }
                log.info("已清理旧清单中的 {} 个旧向量，随后执行全量重建", stale.size());
            } catch (Exception e) {
                log.warn("清理旧向量失败（继续全量重建）: {}", e.toString());
            }
        }
        log.info("首次运行，执行全量索引并构建增量清单...");
        try {
            incrementalDocIngestor.scanAndUpdate();
            log.info("✅ RAG全量索引完成，增量清单已构建");
        } catch (Exception e) {
            log.error("❌ RAG全量索引失败", e);
        }
        log.info("========================");
    }
}
