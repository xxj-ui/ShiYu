package com.shanyangcode.infintechatagent.job;

import com.shanyangcode.infintechatagent.rag.incremental.IncrementalDocIngestor;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 定时扫描文档目录，通过 IncrementalDocIngestor 执行增量更新。
 * 取代原有的基于文件时间戳的全量重载方案。
 */
@Component
@Slf4j
public class RagAutoReloadJob {

    @Resource
    private IncrementalDocIngestor incrementalDocIngestor;

    @Scheduled(fixedRate = 300000) // 每 5 分钟检查一次
    public void autoReloadDocuments() {
        log.debug("🔄 开始增量扫描文档目录...");
        try {
            incrementalDocIngestor.scanAndUpdate();
        } catch (Exception e) {
            log.error("❌ 增量扫描失败", e);
        }
    }
}
