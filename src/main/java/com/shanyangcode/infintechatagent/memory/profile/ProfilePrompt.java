package com.shanyangcode.infintechatagent.memory.profile;

import java.util.ArrayList;
import java.util.List;

/**
 * 档案卡的提示词渲染：条数与字数双上限，超出按"最旧先丢"截断并注明省略条数。
 *
 * <p>输入已按 {@code updated_at} 倒序（新→旧）。纯函数，便于单测。
 */
public final class ProfilePrompt {

    private ProfilePrompt() {
    }

    /** 注入用的最小条目形态，避免 prompt 层依赖持久化实体 */
    public record Entry(String kind, String content) {
    }

    public record Rendered(String text, int included, int omitted) {
        public boolean hasContent() {
            return included > 0;
        }
    }

    public static Rendered render(List<Entry> entriesNewestFirst, int maxItems, int maxChars) {
        if (entriesNewestFirst == null || entriesNewestFirst.isEmpty()) {
            return new Rendered("", 0, 0);
        }
        List<String> lines = new ArrayList<>();
        int chars = 0;
        for (Entry entry : entriesNewestFirst) {
            if (lines.size() >= maxItems) {
                break;
            }
            String line = "- " + entry.kind() + "：" + entry.content();
            if (chars + line.length() > maxChars) {
                break;
            }
            lines.add(line);
            chars += line.length();
        }
        int omitted = entriesNewestFirst.size() - lines.size();
        if (lines.isEmpty()) {
            return new Rendered("", 0, omitted);
        }

        StringBuilder sb = new StringBuilder("[用户档案]\n");
        for (String line : lines) {
            sb.append(line).append('\n');
        }
        if (omitted > 0) {
            sb.append("（另有 ").append(omitted).append(" 条已省略）\n");
        }
        return new Rendered(sb.toString(), lines.size(), omitted);
    }
}
