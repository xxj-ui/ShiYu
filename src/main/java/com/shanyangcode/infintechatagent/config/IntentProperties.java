package com.shanyangcode.infintechatagent.config;

import jakarta.annotation.PostConstruct;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * 意图识别配置（openspec: add-intent-routing；设计见 docs/design/意图识别设计.md §7）。
 *
 * <p>{@code intent.enabled=false} 时整条链路跳过、行为回到现状（全量工具）。
 */
@Configuration
@ConfigurationProperties(prefix = "intent")
@Data
@Slf4j
public class IntentProperties {

    /** 总开关：false 时 FAQ 快答与三路识别都跳过，等于现状 */
    private boolean enabled = true;

    private Faq faq = new Faq();

    private Recognition recognition = new Recognition();

    @Data
    public static class Faq {
        /** FAQ 精确快答开关 */
        private boolean enabled = true;
    }

    @Data
    public static class Recognition {
        /** 三路并发识别开关 */
        private boolean enabled = true;
        /** 三路共享 deadline（毫秒） */
        private long timeoutMs = 2500;
        /** 并发线程池大小 */
        private int poolSize = 6;
        /** 情绪识别开关（关掉只跑意图 + 澄清两路） */
        private boolean emotionEnabled = true;
        /** 每路模型输出上限（token） */
        private int maxTokens = 128;
    }

    @PostConstruct
    public void init() {
        log.info("=== 意图识别配置已加载：enabled={} faq={} recognition={} timeoutMs={} poolSize={} emotion={} maxTokens={} ===",
                enabled, faq.isEnabled(), recognition.isEnabled(), recognition.getTimeoutMs(),
                recognition.getPoolSize(), recognition.isEmotionEnabled(), recognition.getMaxTokens());
    }
}
