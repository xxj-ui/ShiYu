package com.shanyangcode.infintechatagent.intent;

import java.text.Normalizer;

/**
 * FAQ 精确匹配的归一化（设计 §3.2）：只做机械变换，不做同义改写。
 *
 * <p>规则：strip → NFKC（全角转半角）→ 去掉所有空白 → 去掉所有标点。
 * 加载与查询两端都走这里，避免两边不一致导致"存进去了查不到"。
 */
public final class FaqNormalizer {

    private FaqNormalizer() {
    }

    public static String normalize(String text) {
        if (text == null) {
            return "";
        }
        String s = Normalizer.normalize(text.strip(), Normalizer.Form.NFKC);
        s = s.replaceAll("[\\p{Z}\\s]+", "");
        s = s.replaceAll("\\p{P}+", "");
        return s;
    }
}
