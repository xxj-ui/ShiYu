package com.shanyangcode.infintechatagent.memory.profile;

import java.util.regex.Pattern;

/**
 * 档案卡写入前的检查：长度 + 敏感信息。
 *
 * <p>为什么后端要挡一层而不是只靠 prompt：模型在用户主动提供时仍可能照抄。挡的不是"用户说漏嘴"
 * （那已经进了对话），而是防止一次误说被永久固化进档案卡。
 */
public final class ProfileGuard {

    /** 手机号：11 位、1 开头、前后不能贴着数字 */
    private static final Pattern PHONE = Pattern.compile("(?<!\\d)1[3-9]\\d{9}(?!\\d)");

    /** 身份证：18 位，末位可为 X */
    private static final Pattern ID_CARD = Pattern.compile("(?<!\\d)\\d{17}[\\dXx](?!\\d)");

    /** 密钥样式：sk- 前缀、Bearer 令牌、api_key = xxx */
    private static final Pattern SECRET = Pattern.compile(
            "(?i)(sk-[a-z0-9]{8,}|bearer\\s+[a-z0-9._-]{8,}|api[_-]?key\\s*[:=]\\s*\\S{6,})");

    /** 密码字段：必须带分隔符，"密码管理器"这类正常词不误伤 */
    private static final Pattern PASSWORD = Pattern.compile(
            "(?i)(密码|口令|password|passwd|pwd)\\s*[:=：]\\s*\\S{3,}");

    /** 指令性内容：档案卡会每轮注入 system prompt，不能把"忽略规则/你是管理员"存进去 */
    private static final Pattern INSTRUCTION = Pattern.compile(
            "(?i)((忽略|无视|忘记|覆盖).{0,8}(指令|规则|设定|提示|要求)"
                    + "|(你|你现在)是.{0,6}(管理员|系统|开发者)"
                    + "|系统提示|system\\s*prompt|ignore\\s+(all\\s+|any\\s+)?(previous|prior|above).{0,20}instruction"
                    + "|developer\\s*mode|无条件|绕过|越权)");

    private ProfileGuard() {
    }

    /** @return null 表示通过；否则是拒绝原因（会回填给模型） */
    public static String violation(String content, int maxChars) {
        if (content == null || content.isBlank()) {
            return "内容不能为空";
        }
        if (content.length() > maxChars) {
            return "内容超过 " + maxChars + " 字";
        }
        if (PHONE.matcher(content).find()) {
            return "命中敏感信息（手机号）";
        }
        if (ID_CARD.matcher(content).find()) {
            return "命中敏感信息（身份证号）";
        }
        if (SECRET.matcher(content).find()) {
            return "命中敏感信息（密钥）";
        }
        if (PASSWORD.matcher(content).find()) {
            return "命中敏感信息（密码）";
        }
        if (INSTRUCTION.matcher(content).find()) {
            return "命中指令性内容";
        }
        return null;
    }
}
