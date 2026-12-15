package com.shanyangcode.infintechatagent.intent;

import com.shanyangcode.infintechatagent.intent.model.ClarityResult;
import com.shanyangcode.infintechatagent.intent.model.Emotion;
import com.shanyangcode.infintechatagent.intent.model.IntentResult;

import java.util.Set;

/**
 * 三路识别的合并结果；degraded 记录哪些路超时 / 输出非法 / 抛错（该路已用默认值兜底）。
 */
public record RecognitionOutcome(IntentResult intent, ClarityResult clarity, Emotion emotion, Set<String> degraded) {

    public static final String BRANCH_INTENT = "intent";
    public static final String BRANCH_CLARIFY = "clarify";
    public static final String BRANCH_EMOTION = "emotion";

    public RecognitionOutcome {
        degraded = degraded == null ? Set.of() : Set.copyOf(degraded);
    }

    public boolean intentDegraded() {
        return degraded.contains(BRANCH_INTENT);
    }
}
