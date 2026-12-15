package com.shanyangcode.infintechatagent.intent;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** FAQ 归一化（设计 §3.2）：只做机械变换 */
class FaqNormalizerTest {

    @Test
    @DisplayName("去首尾空白、全角标点、内部空白")
    void stripsWhitespaceAndPunctuation() {
        assertEquals("客服电话", FaqNormalizer.normalize("  客服电话？ "));
        assertEquals("客服电话是多少", FaqNormalizer.normalize("客服 电话 是多少?"));
        assertEquals("怎么开发票", FaqNormalizer.normalize("怎么开发票！"));
    }

    @Test
    @DisplayName("NFKC 全角转半角")
    void nfkcWidthConversion() {
        assertEquals("ABC123", FaqNormalizer.normalize("ＡＢＣ１２３"));
    }

    @Test
    @DisplayName("null / 空串返回空串")
    void nullAndBlank() {
        assertEquals("", FaqNormalizer.normalize(null));
        assertEquals("", FaqNormalizer.normalize("   "));
    }
}
