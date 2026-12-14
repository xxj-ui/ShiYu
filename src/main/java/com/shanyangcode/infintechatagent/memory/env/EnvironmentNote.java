package com.shanyangcode.infintechatagent.memory.env;

import com.shanyangcode.infintechatagent.memory.window.StoredMessage;
import lombok.extern.slf4j.Slf4j;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * 环境说明：拼到本轮最后一条 user 消息末尾的一句话。
 *
 * <p>三条硬约束（openspec: add-short-term-memory）：
 * <ul>
 *   <li>只拼在 user 消息末尾，不写系统提示词；</li>
 *   <li>不落库 —— 写库用 add() 收到的原始文本；</li>
 *   <li>不进窗口快照 —— 快照存的是原文，说明每轮重新生成。</li>
 * </ul>
 */
@Slf4j
public final class EnvironmentNote {

    private static final DateTimeFormatter FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private EnvironmentNote() {
    }

    public static String render(ClientEnv env, Instant now) {
        ZoneId zone = resolveZone(env);
        ZonedDateTime local = now.atZone(zone);
        return "（当前时间 " + FORMATTER.format(local)
                + "，时区 " + zone.getId()
                + "，界面语言 " + env.uiLang()
                + "，客户端 " + env.os() + " · " + env.browser() + " · " + env.deviceLabel()
                + "）";
    }

    /** 时区字符串非法时回退到默认时区，不影响回答 */
    static ZoneId resolveZone(ClientEnv env) {
        try {
            return ZoneId.of(env.timezone());
        } catch (RuntimeException e) {
            log.warn("非法时区 {}，回退到 {}", env.timezone(), ClientEnv.DEFAULT_TIMEZONE);
            return ZoneId.of(ClientEnv.DEFAULT_TIMEZONE);
        }
    }

    /**
     * 返回一个新列表：最后一条 user 消息的正文后面追加环境说明，其余消息原样保留。
     * 找不到 user 消息时原样返回（空窗口或异常数据都不该报错）。
     */
    public static List<StoredMessage> appendToLastUser(List<StoredMessage> messages, String note) {
        if (messages == null || messages.isEmpty() || note == null || note.isBlank()) {
            return messages == null ? List.of() : messages;
        }
        int target = -1;
        for (int i = messages.size() - 1; i >= 0; i--) {
            if (messages.get(i).isUser()) {
                target = i;
                break;
            }
        }
        if (target < 0) {
            return messages;
        }
        List<StoredMessage> copy = new ArrayList<>(messages);
        StoredMessage original = copy.get(target);
        String content = original.content() == null ? note : original.content() + "\n" + note;
        copy.set(target, new StoredMessage(original.seq(), original.role(), content, original.hasToolCalls()));
        return copy;
    }
}
