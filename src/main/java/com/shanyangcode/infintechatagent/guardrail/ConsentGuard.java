package com.shanyangcode.infintechatagent.guardrail;

import com.shanyangcode.infintechatagent.memory.TurnBuffer;
import com.shanyangcode.infintechatagent.memory.TurnContext;
import com.shanyangcode.infintechatagent.persist.entity.ChatMessageEntity;
import com.shanyangcode.infintechatagent.persist.mapper.ChatMessageMapper;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.regex.Pattern;

/**
 * 建单确认证据检查：不只看提示词，代码也要验证"上一轮助手复述确认 + 本轮用户明确同意"。
 *
 * <p>从 chat_message 取最近几行（倒序）：第一条 user 是当前消息，其后第一条 ai 是上一轮回复。
 * 读不到 / 任何异常一律拒绝（fail-closed）。
 */
@Component
public class ConsentGuard {

    private static final Pattern AFFIRMATIVE = Pattern.compile(
            "(同意|可以|好的|好吧|确认|没问题|提交|建吧|建单|帮我建|帮我提交|登记|就这个|就是这单|是的|^对[，,。！!\\s]?|^嗯|^行)");
    private static final Pattern NEGATIVE = Pattern.compile(
            "(不同意|不可以|不行|不要|不用|取消|算了|先不|暂时不|再想想|拒绝|别.{0,4}(建单|提交|创建|登记))");
    private static final Pattern CONFIRM_ASK = Pattern.compile("(确认|复述|是否|同意|请回复|请告诉我|麻烦确认)");
    private static final Pattern TICKET_WORD = Pattern.compile("(建单|创建工单|提交.{0,6}工单|售后工单|工单)");

    private final ChatMessageMapper chatMessageMapper;

    public ConsentGuard(ChatMessageMapper chatMessageMapper) {
        this.chatMessageMapper = chatMessageMapper;
    }

    /** @return true 表示找到"上轮复述确认 + 本轮明确同意"的对话证据 */
    public boolean allows(TurnContext ctx) {
        if (ctx == null || ctx.getUserId() == null || ctx.getSessionId() == null) {
            return false;
        }
        try {
            List<ChatMessageEntity> rows = chatMessageMapper.selectRecent(ctx.getUserId(), ctx.getSessionId(), 8);
            if (rows == null || rows.isEmpty()) {
                return false;
            }
            String currentUser = null;
            String previousAi = null;
            boolean seenUser = false;
            for (ChatMessageEntity row : rows) {
                String role = row.getRole() == null ? "" : row.getRole().toLowerCase();
                String content = row.getContent() == null ? "" : row.getContent().strip();
                if (content.isEmpty() || TurnBuffer.TOOL_CALL_PLACEHOLDER.equals(content)) {
                    continue;
                }
                if ("user".equals(role)) {
                    if (!seenUser) {
                        currentUser = content;
                        seenUser = true;
                    } else {
                        break;
                    }
                } else if ("ai".equals(role) && seenUser) {
                    previousAi = content;
                    break;
                }
            }
            if (currentUser == null || previousAi == null) {
                return false;
            }
            if (NEGATIVE.matcher(currentUser).find()) {
                return false;
            }
            boolean agreed = AFFIRMATIVE.matcher(currentUser).find();
            boolean asked = CONFIRM_ASK.matcher(previousAi).find() && TICKET_WORD.matcher(previousAi).find();
            return agreed && asked;
        } catch (RuntimeException e) {
            return false;
        }
    }
}
