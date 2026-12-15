package com.shanyangcode.infintechatagent.intent.model;

/**
 * 情绪识别取值；UNKNOWN 只出现在识别失败 / 关闭识别时的兜底值，模型不得返回它。
 */
public enum Emotion {
    NEUTRAL,
    DISSATISFIED,
    ANGRY,
    UNKNOWN
}
