package com.shanyangcode.infintechatagent.memory.window;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Redis 实现的单测：不连真 Redis，只验证两件容易写错的事 ——
 * <ol>
 *   <li>传给 Lua 的 ARGV 顺序（版本必须是 ARGV[1]，否则比较逻辑整个失效）；</li>
 *   <li>任何异常都吞掉并按失败处理（缓存故障不能拖垮对话）。</li>
 * </ol>
 * Lua 脚本本身的语义靠集成验证（tasks 第 7 组）。
 */
class RedisSnapshotStoreTest {

    private static final String KEY = "chat:window:1:100";
    private static final String VERSION = "00000000000000000007";

    private StringRedisTemplate redis;
    private ValueOperations<String, String> ops;
    private RedisSnapshotStore store;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redis = mock(StringRedisTemplate.class);
        ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        store = new RedisSnapshotStore(redis);
    }

    @Test
    @DisplayName("读取直接返回原始值")
    void getReturnsRawValue() {
        when(ops.get(KEY)).thenReturn(VERSION + "\n{}");

        assertEquals(VERSION + "\n{}", store.get(KEY));
    }

    @Test
    @DisplayName("读取异常时返回 null，不向上抛")
    void getSwallowsFailure() {
        when(ops.get(KEY)).thenThrow(new RedisConnectionFailureException("down"));

        assertNull(store.get(KEY));
    }

    @Test
    @DisplayName("写入时 ARGV 顺序为 版本、值、TTL")
    void setIfNotOlderPassesArgumentsInOrder() {
        doReturn(1L).when(redis).execute(any(RedisScript.class), anyList(), any(), any(), any());

        assertTrue(store.setIfNotOlder(KEY, VERSION, "body", 60));

        ArgumentCaptor<Object> args = ArgumentCaptor.forClass(Object.class);
        verify(redis).execute(any(RedisScript.class), anyList(),
                args.capture(), args.capture(), args.capture());
        List<Object> captured = args.getAllValues();
        assertEquals(VERSION, captured.get(0), "版本必须作为 ARGV[1] 传给 Lua");
        assertEquals("body", captured.get(1));
        assertEquals("60", captured.get(2));
    }

    @Test
    @DisplayName("Lua 返回 0 表示拒绝降级写")
    void setIfNotOlderRejected() {
        doReturn(0L).when(redis).execute(any(RedisScript.class), anyList(), any(), any(), any());

        assertFalse(store.setIfNotOlder(KEY, VERSION, "body", 60));
    }

    @Test
    @DisplayName("写入异常时返回 false，不向上抛")
    void setIfNotOlderSwallowsFailure() {
        doReturn(null).when(redis).execute(any(RedisScript.class), anyList(), any(), any(), any());

        assertFalse(store.setIfNotOlder(KEY, VERSION, "body", 60));
    }

    @Test
    @DisplayName("删除异常不抛出")
    void deleteSwallowsFailure() {
        when(redis.delete(KEY)).thenThrow(new RedisConnectionFailureException("down"));

        store.delete(KEY);
    }
}
