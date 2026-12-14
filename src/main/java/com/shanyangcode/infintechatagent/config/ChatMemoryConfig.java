package com.shanyangcode.infintechatagent.config;

import jakarta.annotation.PostConstruct;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * 短期记忆配置（openspec: add-short-term-memory）。
 *
 * <p>计量口径是 UTF-8 字节数，不做 token 估算：中文 1 字约 3 字节、约 0.6 token，
 * 因此 81920 字节约等于 16000 token。
 *
 * <p>原来的 {@code max-messages / compression.* / redis.lock.*} 已随旧压缩实现移除：
 * 窗口裁剪改为"整轮 + 字节预算"，锁由 {@code UPDATE ... RETURNING} 分配轮号取代。
 */

@Configuration
@ConfigurationProperties(prefix = "chat.memory")
@Data
@Slf4j
public class ChatMemoryConfig {

    /** 短期记忆窗口参数（openspec: add-short-term-memory） */
    private Window window = new Window();
    private Cache cache = new Cache();

    @PostConstruct
    public void init() {
        log.info("=== 短期记忆配置已加载 ===");
        log.info("窗口上限: {} 字节 / {} 轮 / 保底 {} 轮",
                window.getMaxBytes(), window.getMaxTurns(), window.getMinTurns());
        log.info("窗口快照TTL: {}秒", cache.getTtlSeconds());
        log.info("=========================");
    }

    /** 短期记忆窗口参数：计量口径是 UTF-8 字节数，不是 token 估算 */
    @Data
    public static class Window {
        private int maxBytes = 81920;
        private int maxTurns = 40;
        private int minTurns = 1;
    }

    /** 窗口快照缓存 */
    @Data
    public static class Cache {
        private int ttlSeconds = 86400;
    }
}
