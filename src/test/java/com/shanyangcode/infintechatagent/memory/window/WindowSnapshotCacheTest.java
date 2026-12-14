package com.shanyangcode.infintechatagent.memory.window;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 窗口快照缓存单测：覆盖"版本 + 参数指纹 + 未过期"三条件与"拒绝降级写"。
 *
 * <p>用内存实现替代 Redis，把 {@link SnapshotStore} 的语义（含不降级）在 Java 里复刻一遍；
 * Lua 脚本本身的正确性靠集成验证（tasks 第 7 组）兜。
 */
class WindowSnapshotCacheTest {

    private static final String KEY = WindowSnapshotCache.key(1L, 100L);
    private static final String FINGERPRINT = new WindowParams(81920, 40, 1).fingerprint();

    private InMemoryStore store;
    private WindowSnapshotCache cache;
    private SimpleMeterRegistry registry;

    @BeforeEach
    void setUp() {
        store = new InMemoryStore();
        registry = new SimpleMeterRegistry();
        cache = new WindowSnapshotCache(store, new ObjectMapper(), registry);
    }

    private static List<StoredMessage> messages(String userText) {
        return List.of(
                new StoredMessage(1, StoredMessage.ROLE_USER, userText),
                new StoredMessage(2, StoredMessage.ROLE_AI, "回答"));
    }

    @Test
    @DisplayName("版本与指纹都一致时命中")
    void hitWhenVersionAndFingerprintMatch() {
        cache.put(KEY, 3, FINGERPRINT, messages("你好"), 60);

        List<StoredMessage> cached = cache.get(KEY, 3, FINGERPRINT);

        assertNotNull(cached);
        assertEquals(2, cached.size());
        assertEquals("你好", cached.get(0).content());
        assertEquals(1.0, cache.hitCount());
    }

    @Test
    @DisplayName("版本不一致视为未命中，不回删除")
    void missWhenVersionDiffers() {
        cache.put(KEY, 3, FINGERPRINT, messages("你好"), 60);

        assertNull(cache.get(KEY, 4, FINGERPRINT));
        assertNotNull(store.get(KEY), "未命中不应删除旧快照，由后续覆盖写替换");
        assertEquals(1.0, cache.missCount());
    }

    @Test
    @DisplayName("窗口参数变化后旧快照失效")
    void missWhenFingerprintDiffers() {
        cache.put(KEY, 3, FINGERPRINT, messages("你好"), 60);

        String changed = new WindowParams(40960, 40, 1).fingerprint();

        assertNull(cache.get(KEY, 3, changed));
    }

    @Test
    @DisplayName("过期后视为未命中")
    void missWhenExpired() {
        cache.put(KEY, 3, FINGERPRINT, messages("你好"), 0);

        assertNull(cache.get(KEY, 3, FINGERPRINT));
    }

    @Test
    @DisplayName("低版本写入被拒绝，内容保持新版本")
    void lowerVersionWriteRejected() {
        cache.put(KEY, 10, FINGERPRINT, messages("新的"), 60);

        boolean written = cache.put(KEY, 9, FINGERPRINT, messages("旧的"), 60);

        assertFalse(written);
        List<StoredMessage> cached = cache.get(KEY, 10, FINGERPRINT);
        assertNotNull(cached);
        assertEquals("新的", cached.get(0).content());
    }

    @Test
    @DisplayName("同版本覆盖写（重放幂等）")
    void sameVersionOverwrites() {
        cache.put(KEY, 5, FINGERPRINT, messages("第一次"), 60);

        assertTrue(cache.put(KEY, 5, FINGERPRINT, messages("第二次"), 60));
        assertEquals("第二次", cache.get(KEY, 5, FINGERPRINT).get(0).content());
    }

    @Test
    @DisplayName("内容损坏当作未命中，不抛异常")
    void corruptContentIsMiss() {
        store.raw(KEY, WindowSnapshotCache.formatVersion(3), "not-a-json");

        assertNull(cache.get(KEY, 3, FINGERPRINT));
    }

    @Test
    @DisplayName("值格式：前 20 位是定宽版本号")
    void valueFormatHasFixedWidthVersion() {
        cache.put(KEY, 7, FINGERPRINT, messages("你好"), 60);

        String raw = store.get(KEY);
        assertEquals("00000000000000000007", raw.substring(0, 20));
        assertEquals('\n', raw.charAt(20));
    }

    @Test
    @DisplayName("显式失效后查询为未命中")
    void evictRemovesSnapshot() {
        cache.put(KEY, 3, FINGERPRINT, messages("你好"), 60);

        cache.evict(1L, 100L);

        assertNull(store.get(KEY));
        assertNull(cache.get(KEY, 3, FINGERPRINT));
    }

    /** 复刻 Redis 实现的语义：值前缀 20 位版本 + '\n' + JSON，已有更高版本时不覆盖 */
    private static final class InMemoryStore implements SnapshotStore {

        private final Map<String, String> values = new ConcurrentHashMap<>();

        @Override
        public String get(String key) {
            return values.get(key);
        }

        @Override
        public boolean setIfNotOlder(String key, String version, String value, long ttlSeconds) {
            String existing = values.get(key);
            if (existing != null && existing.substring(0, WindowSnapshotCache.VERSION_WIDTH).compareTo(version) > 0) {
                return false;
            }
            if (ttlSeconds <= 0) {
                values.remove(key);
                return true;
            }
            values.put(key, value);
            return true;
        }

        @Override
        public void delete(String key) {
            values.remove(key);
        }

        void raw(String key, String version, String payload) {
            values.put(key, version + "\n" + payload);
        }
    }
}
