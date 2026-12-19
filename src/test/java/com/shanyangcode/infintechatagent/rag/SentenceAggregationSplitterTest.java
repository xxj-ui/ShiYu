package com.shanyangcode.infintechatagent.rag;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SentenceAggregationSplitterTest {

    private final SentenceAggregationSplitter splitter = new SentenceAggregationSplitter(500, 100, 80);

    @Test
    @DisplayName("短文本（≤500 字）不切，恰好 1 块")
    void shortTextSingleChunk() {
        String text = "拾语商城主营家用小电器与生活用品。所有商品均为品牌自营，支持全国大部分地区配送。";
        List<String> chunks = splitter.splitText(text);
        assertEquals(1, chunks.size());
        assertEquals(text, chunks.get(0));
    }

    @Test
    @DisplayName("1200 字句号完整文档 → 3 块，相邻块 100 字重叠，无块超过 500 字")
    void longDocumentSplitsBySentence() {
        String sentence = "测".repeat(49) + "。"; // 每句 50 字
        String text = sentence.repeat(24);        // 1200 字
        List<String> chunks = splitter.splitText(text);
        assertEquals(3, chunks.size(), "应切成 3 块");
        for (String chunk : chunks) {
            assertTrue(chunk.length() <= 500, "块长度不得超过 500：" + chunk.length());
        }
        for (int i = 0; i + 1 < chunks.size(); i++) {
            String prev = chunks.get(i);
            String next = chunks.get(i + 1);
            String prevTail = prev.substring(prev.length() - 100);
            assertEquals(prevTail, next.substring(0, 100), "相邻块应保留 100 字重叠");
        }
    }

    @Test
    @DisplayName("40 行无句号表格文本：不产生 >500 字的块，同一行不在同一块内重复")
    void tableTextNoOversizeOrDuplication() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 40; i++) {
            sb.append("商品编号 SKU-").append(String.format("%03d", i)).append(" 名称 测试商品 单价 199 元 库存 有货 保修 12 个月\n");
        }
        List<String> chunks = splitter.splitText(sb.toString());
        assertFalse(chunks.isEmpty());
        for (String chunk : chunks) {
            assertTrue(chunk.length() <= 500, "块长度不得超过 500：" + chunk.length());
            String[] lines = chunk.split("\n");
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (String line : lines) {
                if (!line.isBlank()) {
                    assertTrue(seen.add(line.trim()), "同一块内不得重复出现同一行：" + line);
                }
            }
        }
    }

    @Test
    @DisplayName("空文本 / null / 纯空白返回空列表")
    void blankReturnsEmpty() {
        assertTrue(splitter.splitText(null).isEmpty());
        assertTrue(splitter.splitText("").isEmpty());
        assertTrue(splitter.splitText("   \n\t  ").isEmpty());
    }

    @Test
    @DisplayName("参数非法时快速失败")
    void rejectsInvalidParams() {
        boolean thrown = false;
        try {
            new SentenceAggregationSplitter(100, 100, 80);
        } catch (IllegalArgumentException e) {
            thrown = true;
        }
        assertTrue(thrown);
    }
}
