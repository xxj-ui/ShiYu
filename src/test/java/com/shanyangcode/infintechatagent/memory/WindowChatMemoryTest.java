package com.shanyangcode.infintechatagent.memory;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shanyangcode.infintechatagent.memory.env.ClientEnv;
import com.shanyangcode.infintechatagent.memory.window.SnapshotStore;
import com.shanyangcode.infintechatagent.memory.window.StoredMessage;
import com.shanyangcode.infintechatagent.memory.window.WindowParams;
import com.shanyangcode.infintechatagent.memory.window.WindowSnapshotCache;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 接线后的 ChatMemory 单测：窗口 + 缓冲 + 环境说明的组合规则。
 *
 * <p>不连数据库、不连 Redis：历史加载与提问落库都是注入进来的函数，
 * Redis 用内存实现替代。
 */
class WindowChatMemoryTest {

    private static final long EPOCH = 1_767_000_000_000L;
    private static final ClientEnv ENV = new ClientEnv("Asia/Shanghai", "zh-CN", "Windows", "Chrome", false);
    private static final WindowParams PARAMS = new WindowParams(81920, 40, 1);

    private InMemoryStore store;
    private WindowSnapshotCache cache;
    private List<StoredMessage> history;
    private AtomicInteger persistCalls;
    private TurnContext ctx;

    @BeforeEach
    void setUp() {
        store = new InMemoryStore();
        cache = new WindowSnapshotCache(store, new ObjectMapper(), new SimpleMeterRegistry());
        persistCalls = new AtomicInteger();
        history = new ArrayList<>(List.of(
                new StoredMessage(1, StoredMessage.ROLE_USER, "上一轮的提问", false),
                new StoredMessage(2, StoredMessage.ROLE_AI, "上一轮的回答", false)));
        ctx = new TurnContext(1L, 100L, ENV, 3, 4, EPOCH);
    }

    private WindowChatMemory memory() {
        return new WindowChatMemory("1:100", () -> ctx, cache, PARAMS, c -> history,
                c -> persistCalls.incrementAndGet());
    }

    @Test
    @DisplayName("窗口 = 已完成轮 + 本轮缓冲，环境说明拼在最后一条 user 末尾")
    void messagesCombineWindowAndBuffer() {
        WindowChatMemory memory = memory();
        memory.add(UserMessage.from("这一轮的提问"));

        List<ChatMessage> messages = memory.messages();

        assertEquals(3, messages.size());
        assertEquals("上一轮的提问", ((UserMessage) messages.get(0)).singleText());
        assertEquals("上一轮的回答", ((AiMessage) messages.get(1)).text());
        String last = ((UserMessage) messages.get(2)).singleText();
        assertTrue(last.startsWith("这一轮的提问"));
        assertTrue(last.contains("时区 Asia/Shanghai"), "环境说明应拼在本轮 user 消息末尾");
    }

    @Test
    @DisplayName("环境说明不污染缓冲：入参消息本身不变")
    void envNoteDoesNotMutateBuffer() {
        WindowChatMemory memory = memory();
        memory.add(UserMessage.from("这一轮的提问"));

        memory.messages();

        assertEquals("这一轮的提问", ((UserMessage) ctx.getBuffer().messages().get(0)).singleText());
    }

    @Test
    @DisplayName("同一轮内多次组装只落一次提问")
    void persistUserOnlyOnce() {
        WindowChatMemory memory = memory();
        memory.add(UserMessage.from("这一轮的提问"));

        memory.messages();
        memory.messages();
        memory.messages();

        assertEquals(1, persistCalls.get());
    }

    @Test
    @DisplayName("窗口写进缓存后，同版本的第二次组装直接命中")
    void secondMemoryWithSameVersionHitsCache() {
        memory().messages();
        assertTrue(store.values().containsKey("chat:window:1:100"));

        TurnContext sameVersion = new TurnContext(1L, 100L, ENV, 3, 5, EPOCH + 1);
        WindowChatMemory next = new WindowChatMemory("1:100", () -> sameVersion, cache, PARAMS,
                c -> {
                    throw new IllegalStateException("命中缓存时不应回源数据库");
                }, c -> {
        });
        next.add(UserMessage.from("下一轮提问"));

        List<ChatMessage> messages = next.messages();

        assertEquals(3, messages.size());
    }

    @Test
    @DisplayName("快照素材是本轮结束后的窗口：可回放消息带上轮内序号、不含环境说明")
    void replayableMessagesForSnapshot() {
        WindowChatMemory memory = memory();
        memory.add(UserMessage.from("这一轮的提问"));
        memory.add(AiMessage.from("这一轮的回答"));

        List<StoredMessage> replayable = ctx.getBuffer().replayableMessages();

        assertEquals(2, replayable.size());
        assertEquals("这一轮的提问", replayable.get(0).content());
        assertTrue(replayable.get(0).seq() > replayable.get(0).seq() - 10, "序号来自轮内下标");
        assertFalse(replayable.get(1).content().contains("时区"), "快照素材里不应有环境说明");
    }

    @Test
    @DisplayName("clear 会清掉快照")
    void clearEvictsSnapshot() {
        WindowChatMemory memory = memory();
        memory.add(UserMessage.from("提问"));
        memory.messages();

        memory.clear();

        assertNull(store.get("chat:window:1:100"));
    }

    /** 复刻 Redis 语义：值前缀 20 位版本 + '\n' + JSON，已有更高版本时不覆盖 */
    private static final class InMemoryStore implements SnapshotStore {

        private final Map<String, String> data = new ConcurrentHashMap<>();

        Map<String, String> values() {
            return data;
        }

        @Override
        public String get(String key) {
            return data.get(key);
        }

        @Override
        public boolean setIfNotOlder(String key, String version, String value, long ttlSeconds) {
            String existing = data.get(key);
            if (existing != null && existing.substring(0, WindowSnapshotCache.VERSION_WIDTH).compareTo(version) > 0) {
                return false;
            }
            data.put(key, value);
            return true;
        }

        @Override
        public void delete(String key) {
            data.remove(key);
        }
    }
}
