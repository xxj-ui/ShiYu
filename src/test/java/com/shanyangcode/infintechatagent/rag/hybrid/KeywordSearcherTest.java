package com.shanyangcode.infintechatagent.rag.hybrid;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KeywordSearcherTest {

    private static KeywordSearcher sample() {
        KeywordSearcher searcher = new KeywordSearcher();
        searcher.index("v-freight", "02-政策/退货运费.md\n退货运费：质量问题导致的退货，运费由平台承担；无理由退货运费由用户承担。", "02-政策/退货运费.md");
        searcher.index("v-pay", "02-政策/支付与优惠券.md\n支付方式：支持微信支付、支付宝与银行卡；不支持货到付款，不支持分期付款。", "02-政策/支付与优惠券.md");
        return searcher;
    }

    @Test
    @DisplayName("命中返回按分降序；相关文档排在前面")
    void hitOrderedByScore() {
        KeywordSearcher searcher = sample();
        List<KeywordSearcher.Hit> hits = searcher.search("质量问题退货运费谁承担", 5);
        assertFalse(hits.isEmpty());
        assertEquals("v-freight", hits.get(0).vectorId());
        assertEquals("02-政策/退货运费.md", hits.get(0).fileName());
        assertTrue(hits.get(0).text().contains("退货运费"));
        assertTrue(hits.get(0).score() > 0);
    }

    @Test
    @DisplayName("英文数字整词命中（型号/关键词）")
    void asciiTokenHit() {
        KeywordSearcher searcher = new KeywordSearcher();
        searcher.index("v-goods", "01-产品/产品介绍.md\n静音加湿器 4L，型号 HUM-4L-WH", "产品介绍.md");
        List<KeywordSearcher.Hit> hits = searcher.search("HUM-4L-WH 型号", 3);
        assertEquals(1, hits.size());
        assertEquals("v-goods", hits.get(0).vectorId());
    }

    @Test
    @DisplayName("无交集或纯停用词查询返回空")
    void noOverlapReturnsEmpty() {
        KeywordSearcher searcher = sample();
        assertTrue(searcher.search("的 了 吗", 5).isEmpty());
        assertTrue(searcher.search("以旧换新会员积分", 5).isEmpty());
        assertTrue(searcher.search("", 5).isEmpty());
        assertTrue(searcher.search("运费", 0).isEmpty());
    }

    @Test
    @DisplayName("remove 后不再命中，再索引可恢复")
    void removeThenReindex() {
        KeywordSearcher searcher = sample();
        searcher.remove("v-freight");
        assertEquals(1, searcher.size());
        assertTrue(searcher.search("质量问题退货运费", 5).stream().noneMatch(h -> h.vectorId().equals("v-freight")));
        searcher.index("v-freight", "02-政策/退货运费.md\n退货运费由责任方承担", "02-政策/退货运费.md");
        assertTrue(searcher.search("退货运费", 5).stream().anyMatch(h -> h.vectorId().equals("v-freight")));
    }

    @Test
    @DisplayName("topK 截断生效")
    void respectsTopK() {
        KeywordSearcher searcher = new KeywordSearcher();
        for (int i = 0; i < 5; i++) {
            searcher.index("v-" + i, "文档\n退货运费规则说明 " + i, "f" + i + ".md");
        }
        assertEquals(2, searcher.search("退货运费", 2).size());
    }
}
