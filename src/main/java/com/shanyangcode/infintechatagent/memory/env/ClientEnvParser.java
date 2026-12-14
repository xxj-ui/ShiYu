package com.shanyangcode.infintechatagent.memory.env;

import java.util.Locale;

/**
 * 从请求头与请求体解析会话元数据。
 *
 * <p>时区只能由前端提供（服务端无法得知客户端时区），其余两项服务端自己取：
 * {@code ui_lang} 来自 {@code Accept-Language}，设备信息来自 {@code User-Agent}。
 *
 * <p>解析保持"够用即可"：只区分六种 OS / 六种浏览器与是否移动端，不做完整 UA 库。
 * 解析失败一律回退 Unknown，绝不抛异常 —— 元数据缺失不能影响回答。
 */
public final class ClientEnvParser {

    private ClientEnvParser() {
    }

    public static ClientEnv parse(String userAgent, String acceptLanguage, String timezone) {
        String tz = (timezone == null || timezone.isBlank()) ? ClientEnv.DEFAULT_TIMEZONE : timezone.trim();
        String lang = parseLanguage(acceptLanguage);
        String ua = userAgent == null ? "" : userAgent;
        return new ClientEnv(tz, lang, parseOs(ua), parseBrowser(ua), isMobile(ua));
    }

    /** 取 Accept-Language 的主语言：zh-CN,zh;q=0.9,en;q=0.8 -> zh-CN */
    static String parseLanguage(String acceptLanguage) {
        if (acceptLanguage == null || acceptLanguage.isBlank()) {
            return ClientEnv.DEFAULT_LANG;
        }
        String first = acceptLanguage.split(",")[0].trim();
        int semicolon = first.indexOf(';');
        if (semicolon > 0) {
            first = first.substring(0, semicolon).trim();
        }
        return first.isEmpty() ? ClientEnv.DEFAULT_LANG : first;
    }

    static String parseOs(String ua) {
        String lower = ua.toLowerCase(Locale.ROOT);
        if (lower.contains("android")) {
            return "Android";
        }
        if (lower.contains("iphone") || lower.contains("ipad") || lower.contains("ios")) {
            return "iOS";
        }
        if (lower.contains("windows")) {
            return "Windows";
        }
        if (lower.contains("mac os") || lower.contains("macintosh")) {
            return "macOS";
        }
        if (lower.contains("linux")) {
            return "Linux";
        }
        return "Unknown";
    }

    static String parseBrowser(String ua) {
        String lower = ua.toLowerCase(Locale.ROOT);
        if (lower.contains("micromessenger")) {
            return "WeChat";
        }
        if (lower.contains("edg/")) {
            return "Edge";
        }
        if (lower.contains("firefox")) {
            return "Firefox";
        }
        if (lower.contains("chrome") || lower.contains("crios")) {
            return "Chrome";
        }
        if (lower.contains("safari")) {
            return "Safari";
        }
        return "Unknown";
    }

    static boolean isMobile(String ua) {
        String lower = ua.toLowerCase(Locale.ROOT);
        return lower.contains("mobile")
                || lower.contains("android")
                || lower.contains("iphone")
                || lower.contains("ipad");
    }
}
