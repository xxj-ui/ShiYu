package com.shanyangcode.infintechatagent.memory.window;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shanyangcode.infintechatagent.config.ChatMemoryConfig;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

/**
 * 窗口快照缓存：Redis 里只存"派生视图"，PostgreSQL 才是真相。
 *
 * <p>值格式：{@code 20 位定宽版本号 + '\n' + JSON}。版本号放在值外面是为了让写入时的
 * 版本比较在 Redis 端一次完成（Lua 里不用解析 JSON）。
 *
 * <p>命中要同时满足三个条件：版本相等、参数指纹相等、未过期。任一不满足就当作未命中，
 * 由调用方回源数据库重建并**覆盖写** —— 不删除：删除在并发下会误删别的请求刚写入的新快照。
 */
@Slf4j
@Component
public class WindowSnapshotCache {

    /** 版本号定宽位数，字符串字典序比较等于数值比较 */
    public static final int VERSION_WIDTH = 20;

    private static final String KEY_PREFIX = "chat:window:";
    private static final char SEPARATOR = '\n';

    private final SnapshotStore store;
    private final ObjectMapper objectMapper;
    private final Counter hitCounter;
    private final Counter missCounter;
    private final Counter failCounter;
    /** 快照 TTL 秒数，来自配置；测试用三参构造器时取默认值 */
    private final long ttlSeconds;

    /** 供单测使用：固定 24 小时 TTL */
    public WindowSnapshotCache(SnapshotStore store, ObjectMapper objectMapper, MeterRegistry meterRegistry) {
        this(store, objectMapper, meterRegistry, 86_400L);
    }

    @Autowired
    public WindowSnapshotCache(SnapshotStore store, ObjectMapper objectMapper, MeterRegistry meterRegistry,
                               ChatMemoryConfig memoryConfig) {
        this(store, objectMapper, meterRegistry,
                Math.max(1, memoryConfig.getCache().getTtlSeconds()));
    }

    public WindowSnapshotCache(SnapshotStore store, ObjectMapper objectMapper, MeterRegistry meterRegistry,
                               long ttlSeconds) {
        this.store = store;
        this.objectMapper = objectMapper;
        this.ttlSeconds = ttlSeconds;
        this.hitCounter = Counter.builder("window.cache.hit").description("窗口快照命中次数").register(meterRegistry);
        this.missCounter = Counter.builder("window.cache.miss").description("窗口快照未命中次数").register(meterRegistry);
        this.failCounter = Counter.builder("window.cache.fail").description("窗口快照写入放弃/失败次数").register(meterRegistry);
    }

    public static String key(Long userId, Long sessionId) {
        return KEY_PREFIX + userId + ":" + sessionId;
    }

    /** 未命中或校验失败返回 null，不抛异常 */
    public List<StoredMessage> get(String key, long version, String fingerprint) {
        String raw = store.get(key);
        if (raw == null || raw.length() <= VERSION_WIDTH + 1 || raw.charAt(VERSION_WIDTH) != SEPARATOR) {
            missCounter.increment();
            return null;
        }
        try {
            long cachedVersion = Long.parseLong(raw.substring(0, VERSION_WIDTH));
            SnapshotPayload payload = objectMapper.readValue(
                    raw.substring(VERSION_WIDTH + 1), SnapshotPayload.class);
            boolean versionOk = cachedVersion == version;
            boolean fingerprintOk = fingerprint != null && fingerprint.equals(payload.fingerprint());
            boolean notExpired = payload.expiresAt() > Instant.now().getEpochSecond();
            if (versionOk && fingerprintOk && notExpired) {
                hitCounter.increment();
                return payload.messages();
            }
            missCounter.increment();
            log.debug("窗口快照校验未通过 key={} 版本一致={} 指纹一致={} 未过期={}",
                    key, versionOk, fingerprintOk, notExpired);
            return null;
        } catch (Exception e) {
            missCounter.increment();
            log.warn("窗口快照内容损坏，当作未命中 key={}: {}", key, e.getMessage());
            return null;
        }
    }

    /** @return true 已写入；false 因已有更高版本而放弃（不是错误） */
    public boolean put(String key, long version, String fingerprint,
                       List<StoredMessage> messages, long ttlSeconds) {
        try {
            long expiresAt = Instant.now().getEpochSecond() + ttlSeconds;
            SnapshotPayload payload = new SnapshotPayload(fingerprint, expiresAt, messages);
            String value = formatVersion(version) + SEPARATOR + objectMapper.writeValueAsString(payload);
            boolean written = store.setIfNotOlder(key, formatVersion(version), value, ttlSeconds);
            if (!written) {
                failCounter.increment();
                log.debug("窗口快照写入被拒绝（已有更高版本）key={} version={}", key, version);
            }
            return written;
        } catch (Exception e) {
            failCounter.increment();
            log.warn("窗口快照序列化失败 key={}: {}", key, e.getMessage());
            return false;
        }
    }

    public void evict(Long userId, Long sessionId) {
        store.delete(key(userId, sessionId));
    }

    /** 快照 TTL 秒数，供写入方使用 */
    public long ttlSeconds() {
        return Math.max(1, ttlSeconds);
    }

    public double hitCount() {
        return hitCounter.count();
    }

    public double missCount() {
        return missCounter.count();
    }

    static String formatVersion(long version) {
        return String.format("%0" + VERSION_WIDTH + "d", version);
    }

    /** 缓存条目内容。字段名进 JSON，改这里等于改缓存格式，需要同时升指纹版本 */
    record SnapshotPayload(String fingerprint, long expiresAt, List<StoredMessage> messages) {
        @JsonCreator
        SnapshotPayload(@JsonProperty("fingerprint") String fingerprint,
                        @JsonProperty("expiresAt") long expiresAt,
                        @JsonProperty("messages") List<StoredMessage> messages) {
            this.fingerprint = fingerprint;
            this.expiresAt = expiresAt;
            this.messages = List.copyOf(messages == null ? List.of() : messages);
        }
    }
}
