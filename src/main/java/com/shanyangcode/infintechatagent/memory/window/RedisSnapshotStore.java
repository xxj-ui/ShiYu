package com.shanyangcode.infintechatagent.memory.window;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Redis 实现。
 *
 * <p>写入用 Lua 做"拒绝降级"：已存版本大于待写版本时放弃。理由不是并发洁癖 ——
 * 两个请求同时重建时，后完成的一方可能基于更旧的数据，若直接 SET 会把新窗口覆盖成旧窗口，
 * 而版本号又对得上，接下来就一直读旧内容、永不自我修复。
 *
 * <p>版本号用 20 位定宽十进制，字符串字典序比较等价于数值比较（Lua 里数字是双精度，
 * 直接比会在大数上丢精度）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RedisSnapshotStore implements SnapshotStore {

    private static final String PUT_SCRIPT_TEXT = """
            local existing = redis.call('GET', KEYS[1])
            if existing and string.sub(existing, 1, 20) > ARGV[1] then
              return 0
            end
            redis.call('SET', KEYS[1], ARGV[2], 'EX', ARGV[3])
            return 1
            """;

    private static final RedisScript<Long> PUT_SCRIPT =
            new DefaultRedisScript<>(PUT_SCRIPT_TEXT, Long.class);

    private final StringRedisTemplate redisTemplate;

    @Override
    public String get(String key) {
        try {
            return redisTemplate.opsForValue().get(key);
        } catch (Exception e) {
            log.warn("读取窗口快照失败（当作未命中）key={}: {}", key, e.getMessage());
            return null;
        }
    }

    @Override
    public boolean setIfNotOlder(String key, String version, String value, long ttlSeconds) {
        try {
            Long result = redisTemplate.execute(PUT_SCRIPT, List.of(key), version, value,
                    String.valueOf(ttlSeconds));
            return result != null && result == 1L;
        } catch (Exception e) {
            log.warn("写入窗口快照失败 key={}: {}", key, e.getMessage());
            return false;
        }
    }

    @Override
    public void delete(String key) {
        try {
            redisTemplate.delete(key);
        } catch (Exception e) {
            log.warn("删除窗口快照失败 key={}: {}", key, e.getMessage());
        }
    }
}
