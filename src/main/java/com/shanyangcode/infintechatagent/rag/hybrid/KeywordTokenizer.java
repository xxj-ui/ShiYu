package com.shanyangcode.infintechatagent.rag.hybrid;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 关键词路分词（openspec: add-hybrid-rag D2）：中文连续串去停用词后切字符 bigram（单字保留自身），
 * ASCII 字母数字串小写整词。查询与文档使用同一函数，保证两侧切法一致。
 *
 * <p>零依赖：不引 jieba/Lucene；语料只有十几篇时 bigram 足够，失效条件是语料增长到数百篇或出现长文档。
 */
public final class KeywordTokenizer {

    /** 只挡虚词与标点，不挡实词（单字中文如「池」「树」「锁」必须保留） */
    private static final Set<String> STOPWORDS = Set.of(
            "的", "了", "是", "在", "和", "与", "或", "有", "就", "都", "也", "很", "更", "最",
            "这", "那", "哪", "哪些", "什么", "怎么", "如何", "为什么", "是否", "可以", "需要",
            "应该", "以及", "但是", "因为", "所以", "如果", "虽然", "一个", "一些", "一种",
            "我们", "你们", "他们", "我", "你", "他", "她", "它", "其", "之", "而", "则", "被",
            "把", "让", "给", "从", "对", "为", "以", "于", "由", "等", "吧", "吗", "呢", "啊");

    /** 多字停用词按长度倒序，保证先删长词（「为什么」先于「什么」） */
    private static final List<String> MULTI_STOPWORDS = STOPWORDS.stream()
            .filter(w -> w.length() > 1)
            .sorted((a, b) -> b.length() - a.length())
            .toList();

    private KeywordTokenizer() {
    }

    /**
     * 文档侧与查询侧共用的分词函数。
     *
     * @return 词元列表（按出现顺序，保留重复；去重由调用方按语义决定）
     */
    public static List<String> tokenize(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        List<String> tokens = new ArrayList<>();
        String lower = text.toLowerCase(Locale.ROOT);
        int n = lower.length();
        int i = 0;
        while (i < n) {
            char c = lower.charAt(i);
            if (isCjk(c)) {
                int j = i;
                while (j < n && isCjk(lower.charAt(j))) {
                    j++;
                }
                addCjkTokens(lower.substring(i, j), tokens);
                i = j;
            } else if (isAsciiAlnum(c)) {
                int j = i;
                while (j < n && isAsciiAlnum(lower.charAt(j))) {
                    j++;
                }
                tokens.add(lower.substring(i, j));
                i = j;
            } else {
                i++;
            }
        }
        return tokens;
    }

    /** 查询词元去重（保持首次出现顺序） */
    public static List<String> tokenizeUnique(String text) {
        return new ArrayList<>(new LinkedHashSet<>(tokenize(text)));
    }

    private static void addCjkTokens(String run, List<String> tokens) {
        String filtered = run;
        for (String stop : MULTI_STOPWORDS) {
            filtered = filtered.replace(stop, "");
        }
        StringBuilder sb = new StringBuilder(filtered.length());
        for (int i = 0; i < filtered.length(); i++) {
            String ch = String.valueOf(filtered.charAt(i));
            if (!STOPWORDS.contains(ch)) {
                sb.append(ch);
            }
        }
        String s = sb.toString();
        if (s.isEmpty()) {
            return;
        }
        if (s.length() == 1) {
            tokens.add(s);
            return;
        }
        for (int i = 0; i + 1 < s.length(); i++) {
            tokens.add(s.substring(i, i + 2));
        }
    }

    private static boolean isCjk(char c) {
        return c >= '\u4e00' && c <= '\u9fff';
    }

    private static boolean isAsciiAlnum(char c) {
        return (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9');
    }
}
