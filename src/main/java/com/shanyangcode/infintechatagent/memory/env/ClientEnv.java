package com.shanyangcode.infintechatagent.memory.env;

/**
 * 会话元数据：随每轮提问更新，落 chat_session 的三列，并在组装提示词时拼成一句环境说明。
 *
 * @param timezone 客户端 IANA 时区，缺失时为 {@link #DEFAULT_TIMEZONE}
 * @param uiLang   界面语言，取自 Accept-Language 的主语言，缺失时为 zh-CN
 * @param os       操作系统（Windows / macOS / Linux / Android / iOS / Unknown）
 * @param browser  浏览器（Chrome / Edge / Firefox / Safari / WeChat / Unknown）
 * @param mobile   是否移动端
 */
public record ClientEnv(String timezone, String uiLang, String os, String browser, boolean mobile) {

    public static final String DEFAULT_TIMEZONE = "Asia/Shanghai";
    public static final String DEFAULT_LANG = "zh-CN";

    public static ClientEnv defaults() {
        return new ClientEnv(DEFAULT_TIMEZONE, DEFAULT_LANG, "Unknown", "Unknown", false);
    }

    /** 请求未带时区时是否走了默认值（用于记日志） */
    public boolean usesDefaultTimezone() {
        return DEFAULT_TIMEZONE.equals(timezone);
    }

    public String deviceLabel() {
        return mobile ? "移动端" : "桌面";
    }
}
