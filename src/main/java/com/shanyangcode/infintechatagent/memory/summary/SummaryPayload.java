package com.shanyangcode.infintechatagent.memory.summary;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.List;

/**
 * 会话摘要的结构。固定三段：总览、要点（可指回轮次）、未完成事项。
 *
 * <p>为什么是结构而不是一段自然语言：{@code turnNo} 可以做强校验（必须来自本次输入），
 * 这是唯一能自动发现"模型编造"的手段；自然语言摘要只能靠人看。
 */
public record SummaryPayload(String synopsis, List<KeyPoint> keyPoints, List<String> pendingWork) {

    public record KeyPoint(String text, Integer turnNo) {
    }

    public SummaryPayload {
        keyPoints = keyPoints == null ? List.of() : List.copyOf(keyPoints);
        pendingWork = pendingWork == null ? List.of() : List.copyOf(pendingWork);
    }

    public static SummaryPayload parse(String raw, ObjectMapper mapper) {
        try {
            return mapper.readValue(stripFence(raw), SummaryPayload.class);
        } catch (Exception e) {
            return null;
        }
    }

    public String toJson(ObjectMapper mapper) {
        try {
            return mapper.writeValueAsString(this);
        } catch (Exception e) {
            throw new IllegalStateException("摘要序列化失败", e);
        }
    }

    /** 注入 system 的形态；超过 maxChars 时按"先丢待办、再丢要点末尾"截断 */
    public String toPromptText(int maxChars) {
        String full = render(keyPoints, pendingWork);
        if (full.length() <= maxChars) {
            return full;
        }
        List<String> trimmedWork = pendingWork.isEmpty() ? pendingWork : List.of();
        String withoutWork = render(keyPoints, trimmedWork);
        if (withoutWork.length() <= maxChars) {
            return withoutWork;
        }
        for (int keep = keyPoints.size() - 1; keep >= 0; keep--) {
            String candidate = render(keyPoints.subList(0, keep), trimmedWork);
            if (candidate.length() <= maxChars) {
                return candidate;
            }
        }
        return "- 总览：" + synopsis + "\n";
    }

    private String render(List<KeyPoint> points, List<String> work) {
        StringBuilder sb = new StringBuilder();
        sb.append("- 总览：").append(synopsis == null ? "" : synopsis).append('\n');
        if (!points.isEmpty()) {
            sb.append("- 要点：\n");
            int index = 1;
            for (KeyPoint point : points) {
                sb.append("  ").append(index++).append(". ").append(point.text())
                        .append("（第 ").append(point.turnNo()).append(" 轮）\n");
            }
        }
        if (!work.isEmpty()) {
            sb.append("- 未完成：\n");
            for (String item : work) {
                sb.append("  - ").append(item).append('\n');
            }
        }
        return sb.toString();
    }

    /** 模型经常无视"不要 markdown"，这里容错剥掉 ```json 围栏 */
    static String stripFence(String raw) {
        if (raw == null) {
            return "";
        }
        String text = raw.trim();
        if (text.startsWith("```")) {
            int firstNewline = text.indexOf('\n');
            if (firstNewline > 0) {
                text = text.substring(firstNewline + 1);
            }
            int lastFence = text.lastIndexOf("```");
            if (lastFence >= 0) {
                text = text.substring(0, lastFence);
            }
        }
        return text.trim();
    }
}
