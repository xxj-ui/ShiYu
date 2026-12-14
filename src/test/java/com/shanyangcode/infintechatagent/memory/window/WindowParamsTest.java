package com.shanyangcode.infintechatagent.memory.window;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 窗口参数校验单测：非法配置必须在启动前就炸，而不是运行时按 0 字节窗口把历史全丢光。
 */
class WindowParamsTest {

    @Test
    @DisplayName("默认参数：80 KB / 40 轮 / 保底 1 轮")
    void defaults() {
        WindowParams params = new WindowParams(81920, 40, 1);

        assertEquals(81920, params.maxBytes());
        assertEquals(40, params.maxTurns());
        assertEquals(1, params.minTurns());
    }

    @Test
    @DisplayName("字节上限非法时抛异常")
    void rejectsNonPositiveBytes() {
        assertThrows(IllegalArgumentException.class, () -> new WindowParams(0, 40, 1));
        assertThrows(IllegalArgumentException.class, () -> new WindowParams(-1, 40, 1));
    }

    @Test
    @DisplayName("轮数上限非法时抛异常")
    void rejectsNonPositiveTurns() {
        assertThrows(IllegalArgumentException.class, () -> new WindowParams(81920, 0, 1));
    }

    @Test
    @DisplayName("保底轮数必须落在 [1, maxTurns]")
    void rejectsInvalidMinTurns() {
        assertThrows(IllegalArgumentException.class, () -> new WindowParams(81920, 40, 0));
        assertThrows(IllegalArgumentException.class, () -> new WindowParams(81920, 40, 41));
    }

    @Test
    @DisplayName("指纹随任一参数变化，不随重复创建变化")
    void fingerprintIsStableAndSensitive() {
        WindowParams base = new WindowParams(81920, 40, 1);

        assertEquals(base.fingerprint(), new WindowParams(81920, 40, 1).fingerprint());
        assertNotEquals(base.fingerprint(), new WindowParams(40960, 40, 1).fingerprint());
        assertNotEquals(base.fingerprint(), new WindowParams(81920, 20, 1).fingerprint());
        assertNotEquals(base.fingerprint(), new WindowParams(81920, 40, 2).fingerprint());
    }
}
