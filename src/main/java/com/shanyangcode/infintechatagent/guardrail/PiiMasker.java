package com.shanyangcode.infintechatagent.guardrail;

import java.util.regex.Pattern;

/**
 * 输出侧 PII 脱敏：手机号 / 身份证 / 银行卡 / 邮箱。
 *
 * <p>用字母数字边界做 lookaround，避免误伤订单号（SO20261208001）、工单号（SY-20261213-0007）
 * 这类带字母前缀的业务编号。
 */
public final class PiiMasker {

    private static final Pattern ID_CARD =
            Pattern.compile("(?<![A-Za-z0-9])\\d{17}[\\dXx](?![A-Za-z0-9])");
    private static final Pattern BANK_CARD =
            Pattern.compile("(?<![A-Za-z0-9])\\d{16,19}(?![A-Za-z0-9])");
    private static final Pattern PHONE =
            Pattern.compile("(?<![A-Za-z0-9])1[3-9]\\d{9}(?![A-Za-z0-9])");
    private static final Pattern EMAIL =
            Pattern.compile("([A-Za-z0-9._%+-])[A-Za-z0-9._%+-]*@([A-Za-z0-9.-]+\\.[A-Za-z]{2,})");

    private PiiMasker() {
    }

    public static String mask(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String out = ID_CARD.matcher(text).replaceAll(m -> {
            String s = m.group();
            return s.substring(0, 3) + "***" + s.substring(s.length() - 4);
        });
        out = BANK_CARD.matcher(out).replaceAll(m -> {
            String s = m.group();
            return s.substring(0, 4) + "****" + s.substring(s.length() - 4);
        });
        out = PHONE.matcher(out).replaceAll(m -> {
            String s = m.group();
            return s.substring(0, 3) + "****" + s.substring(s.length() - 4);
        });
        out = EMAIL.matcher(out).replaceAll("$1***@$2");
        return out;
    }
}
