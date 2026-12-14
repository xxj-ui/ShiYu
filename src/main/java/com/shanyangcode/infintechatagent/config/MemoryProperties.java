package com.shanyangcode.infintechatagent.config;

import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import jakarta.annotation.PostConstruct;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 长期记忆配置（openspec: add-long-term-memory）。
 *
 * <p>两组：{@code memory.profile.*} 管档案卡，{@code memory.summary.*} 管会话摘要。
 * 所有"预算类"数字都放在这里，代码里不写死，改口径只需改 yml。
 */
@Configuration
@ConfigurationProperties(prefix = "memory")
@Data
@Slf4j
public class MemoryProperties {

    private Profile profile = new Profile();
    private Summary summary = new Summary();

    @PostConstruct
    public void init() {
        log.info("=== 长期记忆配置已加载 ===");
        log.info("档案卡：条数≤{}，总长≤{}字，单轮写入≤{}条，白名单={}，别名{}条",
                profile.getMaxItems(), profile.getMaxChars(), profile.getMaxWritesPerTurn(),
                profile.getKindWhitelist(), profile.getKindAliases().size());
        log.info("会话摘要：空闲{}分钟或距上次≥{}轮触发，注入≤{}字，每批{}个，活跃范围{}天，失败上限{}次",
                summary.getIdleMinutes(), summary.getTurnsThreshold(), summary.getMaxChars(),
                summary.getBatchSize(), summary.getActiveDays(), summary.getMaxAttempts());
        log.info("==============================");
    }

    @Data
    public static class Profile {
        /** 注入时的条数上限 */
        private int maxItems = 12;
        /** 注入时的总字数上限，超出按 updated_at 旧→新丢弃 */
        private int maxChars = 300;
        /** 单轮最多写入条数 */
        private int maxWritesPerTurn = 3;
        /** 单条内容长度上限 */
        private int maxContentChars = 200;
        /** kind 白名单：白名单外的写入直接拒绝，避免档案碎成近义条目 */
        private List<String> kindWhitelist = List.of("称呼", "答复风格", "沟通偏好", "忌讳", "语言用词");
        /**
         * 别名 → 规范名，写成 "别名=规范名" 的列表。
         *
         * <p>不用 Map：application.yml 里带中文 key 的嵌套 map 在绑定阶段会被 Spring
         * 当成单个字符串（实测报 "No converter found from String to Map"），列表形式没有这个坑。
         */
        private List<String> kindAliases = defaultAliases();

        /** 解析成 Map 供归并使用 */
        public Map<String, String> aliasMap() {
            Map<String, String> aliases = new LinkedHashMap<>();
            for (String pair : kindAliases) {
                if (pair == null) {
                    continue;
                }
                int idx = pair.indexOf('=');
                if (idx <= 0 || idx == pair.length() - 1) {
                    continue;
                }
                aliases.put(pair.substring(0, idx).trim(), pair.substring(idx + 1).trim());
            }
            return aliases;
        }
    }

    @Data
    public static class Summary {
        /** 会话空闲多少分钟后生成"最终版" */
        private int idleMinutes = 30;
        /** 距上次摘要累计多少轮触发增量整合 */
        private int turnsThreshold = 20;
        /** 注入时的字数上限 */
        private int maxChars = 800;
        /** 每批最多处理几个会话 */
        private int batchSize = 5;
        /** 只处理最近多少天内活跃的会话 */
        private int activeDays = 7;
        /** 失败重试上限，超过置 FAILED */
        private int maxAttempts = 3;
        /** RUNNING 超过多少分钟视为卡死，回收成 PENDING */
        private int stuckMinutes = 10;
        /** 总览字数上限 */
        private int synopsisMaxChars = 200;
        /** 要点条数上限 */
        private int keyPointsMax = 8;
        /** 待办条数上限 */
        private int pendingWorkMax = 5;
        /** 单条要点 / 待办的字数上限 */
        private int itemMaxChars = 300;
        /** 生成摘要的模型温度：0 让同一会话多次整合结果稳定 */
        private double temperature = 0.0;
        /** 摘要模型输出 token 上限 */
        private int maxOutputTokens = 2000;
    }

    /**
     * 别名默认值。与 application.yml 保持一致：配置缺失时（例如单测直接 new）也要能正常归并，
     * 否则"工作 → 职业"这类常见写法会被白名单判成非法。
     */
    private static List<String> defaultAliases() {
        return List.of(
                "称呼偏好=称呼",
                "怎么称呼=称呼",
                "叫我=称呼",
                "名字=称呼",
                "回答风格=答复风格",
                "语气=答复风格",
                "详略=答复风格",
                "说话方式=答复风格",
                "联系偏好=沟通偏好",
                "沟通方式=沟通偏好",
                "联系时间=沟通偏好",
                "敏感点=忌讳",
                "禁忌=忌讳",
                "不要提=忌讳",
                "避讳=忌讳",
                "语言=语言用词",
                "用词=语言用词",
                "术语习惯=语言用词");
    }
}
