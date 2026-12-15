package com.shanyangcode.infintechatagent.intent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shanyangcode.infintechatagent.intent.model.ClarityResult;
import com.shanyangcode.infintechatagent.intent.model.Emotion;
import com.shanyangcode.infintechatagent.intent.model.IntentCandidate;
import com.shanyangcode.infintechatagent.intent.model.IntentResult;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.response.ChatResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 三路识别的最小模型客户端（设计 §4.1 / §4.3）：一次调用 = 一个 system prompt + 一条 user 消息，
 * 要求只回 JSON，再严格校验（枚举 / 候选表 / 字段类型）。
 *
 * <p>输出非法一律抛 {@link IllegalArgumentException}，由 {@link RecognitionService} 捕获并记 degraded，
 * 不做"模型输出什么就用什么"的宽松解析。
 */
@Component
@Slf4j
public class RecognitionClient {

    private static final int MAX_QUESTION_CHARS = 200;

    private final ChatModel chatModel;
    private final ObjectMapper objectMapper;
    private final String intentPrompt;
    private final String clarifyPrompt;
    private final String emotionPrompt;

    public RecognitionClient(@Qualifier("intentRecognitionChatModel") ChatModel chatModel,
                             ObjectMapper objectMapper) {
        this.chatModel = chatModel;
        this.objectMapper = objectMapper;
        // 候选清单来自 IntentCandidateCatalog，单一真相：改候选表自动同步到 prompt
        this.intentPrompt = load("system-prompt/intent.txt")
                + "\n\n【候选能力】\n" + IntentCandidateCatalog.promptBlock();
        this.clarifyPrompt = load("system-prompt/clarify.txt");
        this.emotionPrompt = load("system-prompt/emotion.txt");
    }

    /** 意图识别：primary 必须在候选表内；related ≤2、不与 primary 重复、不为 unknown */
    public IntentResult recognizeIntent(String prompt) {
        JsonNode node = call(intentPrompt, prompt);
        JsonNode primaryNode = node.get("primary");
        if (primaryNode == null || !primaryNode.isTextual()) {
            throw new IllegalArgumentException("缺少字符串字段 primary");
        }
        String primary = primaryNode.asText().strip();
        IntentCandidate candidate = IntentCandidateCatalog.find(primary);
        if (candidate == null) {
            throw new IllegalArgumentException("primary 不在候选表内: " + primary);
        }

        List<String> related = new ArrayList<>();
        JsonNode relatedNode = node.get("related");
        if (relatedNode != null && !relatedNode.isNull()) {
            if (!relatedNode.isArray()) {
                throw new IllegalArgumentException("related 不是数组");
            }
            for (JsonNode item : relatedNode) {
                if (!item.isTextual()) {
                    throw new IllegalArgumentException("related 含非字符串");
                }
                related.add(item.asText().strip());
            }
        }
        if (related.size() > 2) {
            throw new IllegalArgumentException("related 超过 2 个");
        }
        for (String r : related) {
            if (r.equals(primary)) {
                throw new IllegalArgumentException("related 与 primary 重复: " + r);
            }
            if (IntentCandidateCatalog.UNKNOWN.equals(r)) {
                throw new IllegalArgumentException("related 不能是 unknown");
            }
            if (IntentCandidateCatalog.find(r) == null) {
                throw new IllegalArgumentException("related 不在候选表内: " + r);
            }
        }
        if (IntentCandidateCatalog.UNKNOWN.equals(primary) && !related.isEmpty()) {
            throw new IllegalArgumentException("primary=unknown 时 related 必须为空");
        }
        return new IntentResult(primary, related);
    }

    /** 澄清识别：needsClarification 必须是布尔；为 true 时 question 非空 */
    public ClarityResult clarify(String prompt) {
        JsonNode node = call(clarifyPrompt, prompt);
        JsonNode flag = node.get("needsClarification");
        if (flag == null || !flag.isBoolean()) {
            throw new IllegalArgumentException("缺少布尔字段 needsClarification");
        }
        boolean needs = flag.booleanValue();
        String question = node.hasNonNull("question") ? node.get("question").asText().strip() : "";
        if (needs && question.isEmpty()) {
            throw new IllegalArgumentException("needsClarification=true 但 question 为空");
        }
        if (question.length() > MAX_QUESTION_CHARS) {
            throw new IllegalArgumentException("question 过长: " + question.length());
        }
        return new ClarityResult(needs, needs ? question : "");
    }

    /** 情绪识别：必须是 NEUTRAL / DISSATISFIED / ANGRY 三值之一（UNKNOWN 是内部兜底值，不接受） */
    public Emotion emotion(String prompt) {
        JsonNode node = call(emotionPrompt, prompt);
        JsonNode node2 = node.get("emotion");
        if (node2 == null || !node2.isTextual()) {
            throw new IllegalArgumentException("缺少字符串字段 emotion");
        }
        String value = node2.asText().strip();
        try {
            Emotion emotion = Emotion.valueOf(value);
            if (emotion == Emotion.UNKNOWN) {
                throw new IllegalArgumentException("emotion 不能是 UNKNOWN");
            }
            return emotion;
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("emotion 非法取值: " + value);
        }
    }

    private JsonNode call(String systemPrompt, String userText) {
        ChatResponse response = chatModel.chat(List.<ChatMessage>of(
                new SystemMessage(systemPrompt), new UserMessage(userText)));
        if (response == null || response.aiMessage() == null) {
            throw new IllegalArgumentException("模型无响应");
        }
        String text = response.aiMessage().text();
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("模型返回空文本");
        }
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start < 0 || end <= start) {
            throw new IllegalArgumentException("模型返回不是 JSON: " + abbreviate(text));
        }
        try {
            return objectMapper.readTree(text.substring(start, end + 1));
        } catch (Exception e) {
            throw new IllegalArgumentException("JSON 解析失败: " + abbreviate(text));
        }
    }

    private static String abbreviate(String text) {
        String s = text.replace('\n', ' ').strip();
        return s.length() <= 120 ? s : s.substring(0, 120) + "…";
    }

    private static String load(String resource) {
        try (InputStream in = new ClassPathResource(resource).getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("读取识别提示词失败: " + resource, e);
        }
    }
}
