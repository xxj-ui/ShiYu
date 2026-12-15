package com.shanyangcode.infintechatagent.intent.model;

/**
 * 澄清识别输出：是否需要先向用户追问；为 true 时 question 非空。
 */
public record ClarityResult(boolean needsClarification, String question) {
}
