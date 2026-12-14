package com.shanyangcode.infintechatagent.memory.profile;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * {@code kind} 归一：去空格、转小写、按别名映射到规范名、再用白名单校验。
 *
 * <p>为什么不用"模型给什么就存什么"：自由命名会让档案碎成一堆近义条目（职业 / 工作 / 岗位 / 方向），
 * 注入时又占预算又读不懂。白名单是 5 个固定类别，别名表放配置里，运营可以随时加词。
 */
public final class ProfileKind {

    private ProfileKind() {
    }

    /** 归一成功时 kind 非空；失败时 reason 说明原因 */
    public record Normalized(String kind, String reason) {

        public boolean ok() {
            return kind != null;
        }

        static Normalized of(String kind) {
            return new Normalized(kind, null);
        }

        static Normalized reject(String reason) {
            return new Normalized(null, reason);
        }
    }

    public static Normalized normalize(String raw, List<String> whitelist, Map<String, String> aliases) {
        if (raw == null || raw.isBlank()) {
            return Normalized.reject("kind 不能为空");
        }
        List<String> allowed = whitelist == null ? List.of() : whitelist;
        String key = raw.trim().toLowerCase(Locale.ROOT);

        if (aliases != null) {
            for (Map.Entry<String, String> entry : aliases.entrySet()) {
                if (entry.getKey() != null && entry.getKey().trim().toLowerCase(Locale.ROOT).equals(key)) {
                    String canonical = entry.getValue();
                    return allowed.contains(canonical)
                            ? Normalized.of(canonical)
                            : Normalized.reject("别名 " + raw + " 指向的 " + canonical + " 不在白名单");
                }
            }
        }

        for (String candidate : allowed) {
            if (candidate != null && candidate.toLowerCase(Locale.ROOT).equals(key)) {
                return Normalized.of(candidate);
            }
        }
        return Normalized.reject("kind 不在白名单：" + raw + "，允许值 " + allowed);
    }
}
