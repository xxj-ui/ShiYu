package com.shanyangcode.infintechatagent.job;

import com.shanyangcode.infintechatagent.rag.incremental.IncrementalDocIngestor;
import com.shanyangcode.infintechatagent.rag.incremental.RagManifest;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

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

    @Override
    public void run(String... args) {
        log.info("=== RAG文档加载启动 ===");
        if (ragManifest.exists()) {
            log.info("增量清单已存在，跳过首次全量加载（将由定时任务执行增量更新）");
            return;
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
