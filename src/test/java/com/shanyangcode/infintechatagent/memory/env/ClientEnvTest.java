package com.shanyangcode.infintechatagent.memory.env;

import com.shanyangcode.infintechatagent.memory.window.StoredMessage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClientEnvTest {

    private static final String CHROME_WIN = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final String EDGE_WIN = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36 Edg/131.0.0.0";
    private static final String WECHAT_ANDROID = "Mozilla/5.0 (Linux; Android 14; V2309A) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Version/4.0 Chrome/111.0.0.0 Mobile Safari/537.36 MicroMessenger/8.0.42";
    private static final String SAFARI_MAC = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 "
            + "(KHTML, like Gecko) Version/17.0 Safari/605.1.15";

    @Test
    @DisplayName("解析 Windows + Chrome + 桌面")
    void parsesChromeWindows() {
        ClientEnv env = ClientEnvParser.parse(CHROME_WIN, "zh-CN,zh;q=0.9", "Asia/Shanghai");

        assertEquals("Windows", env.os());
        assertEquals("Chrome", env.browser());
        assertFalse(env.mobile());
        assertEquals("zh-CN", env.uiLang());
        assertEquals("Asia/Shanghai", env.timezone());
    }

    @Test
    @DisplayName("Edg/ 优先判定为 Edge，不误判成 Chrome")
    void parsesEdge() {
        assertEquals("Edge", ClientEnvParser.parse(EDGE_WIN, null, null).browser());
    }

    @Test
    @DisplayName("微信内置浏览器识别为 WeChat 且是移动端")
    void parsesWeChatMobile() {
        ClientEnv env = ClientEnvParser.parse(WECHAT_ANDROID, null, null);

        assertEquals("WeChat", env.browser());
        assertEquals("Android", env.os());
        assertTrue(env.mobile());
    }

    @Test
    @DisplayName("Safari 不与 Chrome 混淆")
    void parsesSafari() {
        ClientEnv env = ClientEnvParser.parse(SAFARI_MAC, null, null);

        assertEquals("Safari", env.browser());
        assertEquals("macOS", env.os());
    }

    @Test
    @DisplayName("空 UA 与空语言回退默认值")
    void fallbackWhenHeadersMissing() {
        ClientEnv env = ClientEnvParser.parse(null, null, "  ");

        assertEquals("Unknown", env.os());
        assertEquals("Unknown", env.browser());
        assertEquals(ClientEnv.DEFAULT_LANG, env.uiLang());
        assertEquals(ClientEnv.DEFAULT_TIMEZONE, env.timezone());
        assertTrue(env.usesDefaultTimezone());
    }

    @Test
    @DisplayName("Accept-Language 取主语言")
    void parsesLanguage() {
        assertEquals("zh-CN", ClientEnvParser.parseLanguage("zh-CN,zh;q=0.9,en;q=0.8"));
        assertEquals("en-US", ClientEnvParser.parseLanguage("en-US"));
        assertEquals(ClientEnv.DEFAULT_LANG, ClientEnvParser.parseLanguage(""));
        assertEquals(ClientEnv.DEFAULT_LANG, ClientEnvParser.parseLanguage(null));
    }

    @Test
    @DisplayName("环境说明格式固定，含时间/时区/语言/客户端")
    void rendersNote() {
        ClientEnv env = new ClientEnv("Asia/Shanghai", "zh-CN", "Windows", "Chrome", false);

        String note = EnvironmentNote.render(env, Instant.parse("2026-12-12T09:20:00Z"));

        assertEquals("（当前时间 2026-12-12 17:20，时区 Asia/Shanghai，界面语言 zh-CN，客户端 Windows · Chrome · 桌面）", note);
    }

    @Test
    @DisplayName("非法时区回退默认，不抛异常")
    void invalidTimezoneFallsBack() {
        ClientEnv env = new ClientEnv("Mars/Olympus", "zh-CN", "Windows", "Chrome", false);

        String note = EnvironmentNote.render(env, Instant.parse("2026-12-12T09:20:00Z"));

        assertTrue(note.contains("Asia/Shanghai"));
    }

    @Test
    @DisplayName("说明只追加到最后一条 user 消息，其余不变")
    void appendsToLastUserOnly() {
        List<StoredMessage> messages = List.of(
                new StoredMessage(1, StoredMessage.ROLE_USER, "第一问"),
                new StoredMessage(2, StoredMessage.ROLE_AI, "第一答"),
                new StoredMessage(3, StoredMessage.ROLE_USER, "第二问"));

        List<StoredMessage> result = EnvironmentNote.appendToLastUser(messages, "（当前时间 …）");

        assertEquals("第一问", result.get(0).content());
        assertEquals("第一答", result.get(1).content());
        assertEquals("第二问\n（当前时间 …）", result.get(2).content());
        assertEquals("第二问", messages.get(2).content(), "入参不应被修改");
    }

    @Test
    @DisplayName("没有 user 消息时原样返回")
    void noUserMessageReturnsSame() {
        List<StoredMessage> messages = List.of(new StoredMessage(1, StoredMessage.ROLE_AI, "答"));

        assertEquals(messages, EnvironmentNote.appendToLastUser(messages, "（当前时间 …）"));
    }
}
