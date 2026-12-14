package com.shanyangcode.infintechatagent.memory.window;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 窗口组装纯函数单测。对应 openspec 变更 add-short-term-memory 的
 * "窗口按整轮裁剪且保底一轮" 与 "窗口受字节与轮数双上限约束" 两条 Requirement。
 */
class WindowAssemblerTest {

    private static final int MAX_BYTES = 81920;

    private static WindowAssembler assembler(int maxBytes, int maxTurns, int minTurns) {
        return new WindowAssembler(new WindowParams(maxBytes, maxTurns, minTurns));
    }

    private static StoredMessage user(long seq, String text) {
        return new StoredMessage(seq, StoredMessage.ROLE_USER, text);
    }

    private static StoredMessage ai(long seq, String text) {
        return new StoredMessage(seq, StoredMessage.ROLE_AI, text);
    }

    private static StoredMessage aiWithToolCalls(long seq) {
        return new StoredMessage(seq, StoredMessage.ROLE_AI, "", true);
    }

    private static StoredMessage tool(long seq, String text) {
        return new StoredMessage(seq, StoredMessage.ROLE_TOOL, text);
    }

    private static String repeat(char c, int times) {
        return String.valueOf(c).repeat(times);
    }

    @Test
    @DisplayName("空输入返回空窗口")
    void emptyInputReturnsEmpty() {
        WindowResult result = assembler(MAX_BYTES, 40, 1).assemble(List.of());

        assertTrue(result.isEmpty());
        assertEquals(0, result.turns());
        assertTrue(result.coversBeginning());
    }

    @Test
    @DisplayName("单轮会话整轮纳入")
    void singleTurnIncluded() {
        WindowResult result = assembler(MAX_BYTES, 40, 1)
                .assemble(List.of(user(1, "mysql 索引有哪些分类"), ai(2, "聚簇索引和非聚簇索引……")));

        assertEquals(2, result.messages().size());
        assertEquals(1, result.turns());
        assertEquals(1, result.firstSeq());
        assertEquals(0, result.droppedTurns());
    }

    @Test
    @DisplayName("字节上限先触发：从最旧的整轮开始丢")
    void byteLimitDropsOldestTurns() {
        List<StoredMessage> messages = List.of(
                user(1, repeat('a', 50)), ai(2, repeat('b', 50)),
                user(3, repeat('a', 50)), ai(4, repeat('b', 50)),
                user(5, repeat('a', 50)), ai(6, repeat('b', 50)));

        WindowResult result = assembler(250, 40, 1).assemble(messages);

        assertEquals(2, result.turns());
        assertEquals(200, result.bytes());
        assertEquals(1, result.droppedTurns());
        assertEquals(3, result.firstSeq());
    }

    @Test
    @DisplayName("截断落在轮中间时整轮丢弃，窗口首条为 user")
    void truncationNeverSplitsTurn() {
        List<StoredMessage> messages = List.of(
                user(1, repeat('a', 100)), ai(2, repeat('b', 100)),
                user(3, repeat('a', 50)), ai(4, repeat('b', 50)),
                user(5, repeat('a', 50)), ai(6, repeat('b', 50)));

        WindowResult result = assembler(250, 40, 1).assemble(messages);

        assertEquals(2, result.turns());
        assertEquals(StoredMessage.ROLE_USER, result.messages().get(0).role());
        assertEquals(3, result.firstSeq());
        assertEquals(1, result.droppedTurns());
    }

    @Test
    @DisplayName("轮数上限先触发")
    void turnLimitTriggersFirst() {
        List<StoredMessage> messages = List.of(
                user(1, "q1"), ai(2, "a1"),
                user(3, "q2"), ai(4, "a2"),
                user(5, "q3"), ai(6, "a3"));

        WindowResult result = assembler(MAX_BYTES, 2, 1).assemble(messages);

        assertEquals(2, result.turns());
        assertEquals(3, result.firstSeq());
        assertEquals(1, result.droppedTurns());
    }

    @Test
    @DisplayName("单轮自身超上限仍保留（保底一轮）")
    void oversizedSingleTurnKept() {
        WindowResult result = assembler(100, 40, 1)
                .assemble(List.of(user(1, repeat('x', 200)), ai(2, repeat('y', 200))));

        assertEquals(1, result.turns());
        assertEquals(400, result.bytes());
        assertTrue(result.bytes() > 100);
    }

    @Test
    @DisplayName("tool 行与带工具调用的 ai 行不进窗口")
    void toolRowsAndToolCallAiSkipped() {
        List<StoredMessage> messages = List.of(
                user(1, "帮我查一下 mysql 索引"),
                aiWithToolCalls(2),
                tool(3, "【来源：MYSQL数据库.md】聚簇索引……"),
                ai(4, "mysql 的索引分为聚簇索引和非聚簇索引……"));

        WindowResult result = assembler(MAX_BYTES, 40, 1).assemble(messages);

        assertEquals(2, result.messages().size());
        assertEquals(StoredMessage.ROLE_USER, result.messages().get(0).role());
        assertEquals(StoredMessage.ROLE_AI, result.messages().get(1).role());
        assertEquals(1, result.turns());
    }

    @Test
    @DisplayName("首条 user 之前的孤立消息被丢弃")
    void leadingOrphanDropped() {
        List<StoredMessage> messages = List.of(
                ai(1, "上一条回答"),
                user(2, "继续"),
                ai(3, "好的"));

        WindowResult result = assembler(MAX_BYTES, 40, 1).assemble(messages);

        assertEquals(2, result.messages().size());
        assertEquals(2, result.firstSeq());
        assertEquals(StoredMessage.ROLE_USER, result.messages().get(0).role());
    }

    @Test
    @DisplayName("字节数按 UTF-8 计算：中文 1 字 3 字节")
    void bytesCountedAsUtf8() {
        WindowResult result = assembler(MAX_BYTES, 40, 1)
                .assemble(List.of(user(1, "你好"), ai(2, "世界")));

        assertEquals(12, result.bytes());
    }

    @Test
    @DisplayName("参数指纹随配置变化")
    void fingerprintFollowsParams() {
        String base = new WindowParams(81920, 40, 1).fingerprint();

        assertTrue(base.equals(new WindowParams(81920, 40, 1).fingerprint()));
        assertTrue(!base.equals(new WindowParams(40960, 40, 1).fingerprint()));
        assertTrue(!base.equals(new WindowParams(81920, 20, 1).fingerprint()));
    }

    @Test
    @DisplayName("没有 ai 回答的轮（失败/取消）不进窗口")
    void turnWithoutAnswerDropped() {
        List<StoredMessage> messages = List.of(
                user(1, "成功轮的提问"), ai(2, "成功轮的回答"),
                user(3, "失败轮的提问"));

        WindowResult result = assembler(MAX_BYTES, 40, 1).assemble(messages);

        assertEquals(1, result.turns());
        assertEquals(2, result.messages().size());
        assertEquals("成功轮的提问", result.messages().get(0).content());
    }
}
