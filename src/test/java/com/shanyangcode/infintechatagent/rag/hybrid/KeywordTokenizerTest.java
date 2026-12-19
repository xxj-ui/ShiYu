package com.shanyangcode.infintechatagent.rag.hybrid;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KeywordTokenizerTest {

    @Test
    @DisplayName("中文去停用词后切字符 bigram")
    void cjkBigramsAfterStopwordRemoval() {
        List<String> tokens = KeywordTokenizer.tokenize("价保怎么申请");
        assertTrue(tokens.containsAll(List.of("价保", "保申", "申请")), tokens.toString());
        assertFalse(tokens.contains("怎么"), "停用词不应保留: " + tokens);
    }

    @Test
    @DisplayName("ASCII 字母数字整词小写化，连字符/空格是分隔符")
    void asciiWordsLowercased() {
        List<String> tokens = KeywordTokenizer.tokenize("HUM-4L-WH 保修 12 个月");
        assertTrue(tokens.containsAll(List.of("hum", "4l", "wh", "12")), tokens.toString());
        assertTrue(KeywordTokenizer.tokenize("Java 和 Spring Boot").containsAll(List.of("java", "spring", "boot")));
    }

    @Test
    @DisplayName("纯停用词/标点返回空；单字实词保留自身")
    void stopwordsAndSingleChar() {
        assertTrue(KeywordTokenizer.tokenize("的 了 吗 ？").isEmpty());
        assertTrue(KeywordTokenizer.tokenize("，。！？").isEmpty());
        assertEquals(List.of("锁"), KeywordTokenizer.tokenize("锁"));
        assertTrue(KeywordTokenizer.tokenize(null).isEmpty());
    }

    @Test
    @DisplayName("查询去重保持首次出现顺序")
    void uniqueQueryTokens() {
        List<String> tokens = KeywordTokenizer.tokenizeUnique("运费险运费险怎么买");
        assertEquals(tokens.stream().distinct().count(), tokens.size());
        assertTrue(tokens.contains("运费"));
    }
}
