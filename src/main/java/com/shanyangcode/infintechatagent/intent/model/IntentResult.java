package com.shanyangcode.infintechatagent.intent.model;

import java.util.List;

/**
 * 意图识别输出：primary 必填（在候选表内），related 0~2 个（多意图）。
 */
public record IntentResult(String primary, List<String> related) {

    public IntentResult {
        related = related == null ? List.of() : List.copyOf(related);
    }
}
