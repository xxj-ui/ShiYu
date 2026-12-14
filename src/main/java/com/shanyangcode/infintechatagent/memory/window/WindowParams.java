package com.shanyangcode.infintechatagent.memory.window;

/**
 * 窗口组装参数。计量口径是 UTF-8 字节数 —— 不估 token：
 * 中文 1 字约 3 字节、约 0.6 token，因此 81920 字节约等于 16000 token。
 *
 * @param maxBytes 窗口上限（字节）
 * @param maxTurns 轮数上限
 * @param minTurns 保底轮数（单轮自身超上限时仍保留）
 */
public record WindowParams(int maxBytes, int maxTurns, int minTurns) {

    /** 参数指纹参与缓存校验的第二个条件：配置改了但版本号没改时，旧快照必须失效 */
    private static final String FINGERPRINT_VERSION = "w1";

    public WindowParams {
        if (maxBytes <= 0) {
            throw new IllegalArgumentException("maxBytes 必须大于 0");
        }
        if (maxTurns <= 0) {
            throw new IllegalArgumentException("maxTurns 必须大于 0");
        }
        if (minTurns < 1 || minTurns > maxTurns) {
            throw new IllegalArgumentException("minTurns 必须落在 [1, maxTurns]");
        }
    }

    public String fingerprint() {
        return FINGERPRINT_VERSION + ":" + maxBytes + ":" + maxTurns + ":" + minTurns;
    }
}
