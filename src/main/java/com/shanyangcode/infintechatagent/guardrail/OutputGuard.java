package com.shanyangcode.infintechatagent.guardrail;

import com.shanyangcode.infintechatagent.memory.TurnContext;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 输出护栏（确定性、不调模型）：PII 脱敏 + "未调工具却声称已受理"核验 + 编造工单号核验 + 禁用措辞替换。
 *
 * <p>同步入口整段校验；流式入口按句子级 hold-back（句末标点或累计 60 字为一段）逐段校验后放出，
 * 避免跨 chunk 的手机号漏检。持久化侧由 {@code WindowChatMemory.add} 对最终 AiMessage 再跑同一规则，
 * 保证用户看到的 = 落库/进窗口的 = 下一轮回放的。
 */
public final class OutputGuard {

    /** 声称已完成建单/受理的措辞（未成功调 createTicket 时出现即拦截） */
    private static final Pattern CLAIM = Pattern.compile(
            "已(?:为您|帮您|给您)?(?:受理|登记|建单|创建工单|提交工单|生成工单|提交(?:售后)?工单)"
                    + "|工单(?:已|已经)(?:创建|受理|提交|生成)"
                    + "|已(?:为您|帮您|给您)(?:创建|提交)(?:售后)?工单");

    /** 工单号样式 */
    private static final Pattern TICKET_NO = Pattern.compile("SY-\\d{8}-\\d{4}");

    /** 提示词里禁止出现的推脱措辞 → 中性替换 */
    private static final Map<String, String> BANNED = new LinkedHashMap<>();

    static {
        BANNED.put("我是 AI", "我是拾语智能客服");
        BANNED.put("我是AI", "我是拾语智能客服");
        BANNED.put("我没有权限", "我这边无法直接办理该操作");
    }

    static final String CLAIM_FALLBACK =
            "抱歉，这张售后工单还没有创建成功。请先确认「问题描述 + 关联订单 + 回访联系方式」，确认后我再帮您提交。";

    private OutputGuard() {
    }

    /** @param blocked=true 表示整段不可用，text 为替换后的兜底文案 */
    public record Result(String text, List<String> rules, boolean blocked) {
    }

    public static Result sanitize(String text, TurnContext ctx, String userPrompt) {
        if (text == null || text.isEmpty()) {
            return new Result(text, List.of(), false);
        }
        List<String> rules = new ArrayList<>();
        String out = text;

        String masked = PiiMasker.mask(out);
        if (!masked.equals(out)) {
            rules.add("pii");
            out = masked;
        }
        boolean bannedHit = false;
        for (Map.Entry<String, String> entry : BANNED.entrySet()) {
            if (out.contains(entry.getKey())) {
                out = out.replace(entry.getKey(), entry.getValue());
                bannedHit = true;
            }
        }
        if (bannedHit) {
            rules.add("banned");
        }

        if (ctx != null && CLAIM.matcher(out).find() && !ctx.hasSuccessfulTool("createTicket")) {
            rules.add("claim");
            recordAll(rules);
            return new Result(CLAIM_FALLBACK, rules, true);
        }

        if (ctx != null) {
            Matcher matcher = TICKET_NO.matcher(out);
            StringBuilder sb = new StringBuilder();
            boolean replaced = false;
            while (matcher.find()) {
                String no = matcher.group();
                boolean allowed = ctx.getAllowedTicketNos().contains(no)
                        || (userPrompt != null && userPrompt.contains(no));
                matcher.appendReplacement(sb, allowed ? Matcher.quoteReplacement(no) : "（工单号待确认）");
                if (!allowed) {
                    replaced = true;
                }
            }
            matcher.appendTail(sb);
            if (replaced) {
                out = sb.toString();
                rules.add("ticket_no");
            }
        }

        recordAll(rules);
        return new Result(out, rules, false);
    }

    private static void recordAll(List<String> rules) {
        for (String rule : rules) {
            GuardrailMetrics.record(rule);
        }
    }

    /** 当前轮用户消息（取缓冲里最后一条 UserMessage），供持久化侧找 prompt 里的工单号 */
    public static String lastUserText(TurnContext ctx) {
        if (ctx == null) {
            return null;
        }
        List<ChatMessage> messages = ctx.getBuffer().messages();
        for (int i = messages.size() - 1; i >= 0; i--) {
            if (messages.get(i) instanceof UserMessage user && user.hasSingleText()) {
                return user.singleText();
            }
        }
        return null;
    }

    /** 流式护栏：句级 hold-back（句末标点或 60 字切段），逐段 sanitize 后放出 */
    public static Flux<String> guardFlux(Flux<String> source, TurnContext ctx, String userPrompt) {
        return Flux.defer(() -> {
            StreamBuffer buffer = new StreamBuffer(ctx, userPrompt);
            return source.concatMap(chunk -> Flux.fromIterable(buffer.feed(chunk)))
                    .concatWith(Flux.defer(() -> Flux.fromIterable(buffer.finish())));
        });
    }

    private static final class StreamBuffer {

        private static final int MAX_CHARS = 60;
        private static final String BOUNDARY = "。！？!?\n";

        private final TurnContext ctx;
        private final String userPrompt;
        private final StringBuilder pending = new StringBuilder();
        private boolean blocked;
        private boolean fallbackEmitted;

        StreamBuffer(TurnContext ctx, String userPrompt) {
            this.ctx = ctx;
            this.userPrompt = userPrompt;
        }

        List<String> feed(String chunk) {
            if (blocked || chunk == null || chunk.isEmpty()) {
                return List.of();
            }
            pending.append(chunk);
            List<String> out = new ArrayList<>();
            while (!blocked) {
                int cut = boundary();
                if (cut <= 0) {
                    break;
                }
                String segment = pending.substring(0, cut);
                pending.delete(0, cut);
                Result result = sanitize(segment, ctx, userPrompt);
                if (result.blocked()) {
                    if (!fallbackEmitted) {
                        out.add(result.text());
                        fallbackEmitted = true;
                    }
                    blocked = true;
                    pending.setLength(0);
                } else if (!result.text().isEmpty()) {
                    out.add(result.text());
                }
            }
            return out;
        }

        List<String> finish() {
            if (blocked || pending.isEmpty()) {
                return List.of();
            }
            String rest = pending.toString();
            pending.setLength(0);
            Result result = sanitize(rest, ctx, userPrompt);
            if (result.blocked()) {
                return fallbackEmitted ? List.of() : List.of(result.text());
            }
            return result.text().isEmpty() ? List.of() : List.of(result.text());
        }

        private int boundary() {
            int n = pending.length();
            for (int i = 0; i < n; i++) {
                if (BOUNDARY.indexOf(pending.charAt(i)) >= 0) {
                    return i + 1;
                }
            }
            if (n < MAX_CHARS) {
                return 0;
            }
            int cut = MAX_CHARS;
            while (cut > 0 && Character.isDigit(pending.charAt(cut - 1)) && Character.isDigit(pending.charAt(cut))) {
                cut--;
            }
            return cut > 0 ? cut : MAX_CHARS;
        }
    }
}
