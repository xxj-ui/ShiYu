package com.shanyangcode.infintechatagent.rag;

import dev.langchain4j.data.document.Document;
import dev.langchain4j.data.document.DocumentSplitter;
import dev.langchain4j.data.segment.TextSegment;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 句子聚合切块器（openspec: add-hybrid-rag D4）：按句子边界贪心装块，相邻块保留 overlap 重叠，
 * 过短块并入相邻块，不跨文件；无句号长文本（表格）按字符硬切，不产生超限块也不重复叠加。
 *
 * <p>参数：size=500、overlap=100、min_size=80（字符数）。
 */
@Slf4j
public class SentenceAggregationSplitter implements DocumentSplitter {

    /** 句子结束符：中文/英文标点、省略号、换行；英文句号只在后面跟空白或结尾时才算（避免切开 3.14、example.com） */
    private static final Pattern SENTENCE_END = Pattern.compile(
            "[。！？；!?;…\\n]+|(?<=[a-zA-Z0-9)])\\.(?=\\s|$)");

    private final int size;
    private final int overlap;
    private final int minSize;

    public SentenceAggregationSplitter(int size, int overlap, int minSize) {
        if (size <= 0) {
            throw new IllegalArgumentException("size 必须大于 0");
        }
        if (overlap < 0 || overlap >= size) {
            throw new IllegalArgumentException("overlap 必须满足 0 <= overlap < size");
        }
        this.size = size;
        this.overlap = overlap;
        this.minSize = Math.max(0, minSize);
    }

    @Override
    public List<TextSegment> split(Document document) {
        String text = document == null ? null : document.text();
        List<String> chunks = splitText(text);
        List<TextSegment> segments = new ArrayList<>(chunks.size());
        for (String chunk : chunks) {
            segments.add(TextSegment.from(chunk, document.metadata()));
        }
        return segments;
    }

    /** 返回切好的块文本（已去首尾空白，空块被丢弃） */
    public List<String> splitText(String raw) {
        if (raw == null || raw.strip().isEmpty()) {
            return List.of();
        }
        String text = raw.strip();
        if (text.length() <= size) {
            return List.of(text);
        }
        List<int[]> spans = sentenceSpans(text);
        List<int[]> chunks = new ArrayList<>();
        int bufStart = 0;
        int bufEnd = 0;
        boolean hasContent = false;

        for (int[] span : spans) {
            int sentStart = span[0];
            int sentEnd = span[1];
            int sentLen = sentEnd - sentStart;

            // 单句超过 size：没有自然边界，只能按字符硬切（步长 size - overlap）
            if (sentLen > size) {
                if (hasContent) {
                    emit(chunks, text, bufStart, bufEnd);
                    hasContent = false;
                }
                int pos = sentStart;
                while (sentEnd - pos > size) {
                    emit(chunks, text, pos, pos + size);
                    pos += size - overlap;
                }
                bufStart = pos;
                bufEnd = sentEnd;
                hasContent = true;
                continue;
            }
            if (!hasContent) {
                bufStart = sentStart;
                bufEnd = sentEnd;
                hasContent = true;
                continue;
            }
            if (sentEnd - bufStart > size) {
                emit(chunks, text, bufStart, bufEnd);
                // 新块起点 = 上一块结尾往前 overlap 字，同时保证不超过 size
                bufStart = Math.max(bufEnd - overlap, sentEnd - size);
                bufEnd = sentEnd;
            } else {
                bufEnd = sentEnd;
            }
        }
        if (hasContent) {
            emit(chunks, text, bufStart, bufEnd);
        }

        // 合并过短块（< minSize）到相邻块（合并后最多超出 size 约 minSize 字）
        List<int[]> merged = new ArrayList<>();
        for (int[] c : chunks) {
            if (!merged.isEmpty()) {
                int[] prev = merged.get(merged.size() - 1);
                int length = c[1] - c[0];
                int prevLen = prev[1] - prev[0];
                int combined = c[1] - prev[0];
                if ((length < minSize || prevLen < minSize) && combined <= size + minSize) {
                    merged.set(merged.size() - 1, new int[]{prev[0], c[1]});
                    continue;
                }
            }
            merged.add(c);
        }

        List<String> out = new ArrayList<>(merged.size());
        for (int[] c : merged) {
            String chunk = text.substring(c[0], c[1]).strip();
            if (!chunk.isEmpty()) {
                out.add(chunk);
            }
        }
        log.debug("句子聚合切块: {} 字符 → {} 块 (size={}, overlap={}, minSize={})",
                text.length(), out.size(), size, overlap, minSize);
        return out;
    }

    private static void emit(List<int[]> chunks, String text, int start, int end) {
        if (start < end && !text.substring(start, end).strip().isEmpty()) {
            chunks.add(new int[]{start, end});
        }
    }

    /** 每句在原文本中的 [start, end)；纯空白片段丢弃 */
    private static List<int[]> sentenceSpans(String text) {
        List<int[]> spans = new ArrayList<>();
        Matcher matcher = SENTENCE_END.matcher(text);
        int start = 0;
        while (matcher.find()) {
            int end = matcher.end();
            if (!text.substring(start, end).strip().isEmpty()) {
                spans.add(new int[]{start, end});
            }
            start = end;
        }
        if (start < text.length() && !text.substring(start).strip().isEmpty()) {
            spans.add(new int[]{start, text.length()});
        }
        return spans;
    }
}
