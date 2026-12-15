package com.shanyangcode.infintechatagent.intent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shanyangcode.infintechatagent.intent.model.ClarityResult;
import com.shanyangcode.infintechatagent.intent.model.Emotion;
import com.shanyangcode.infintechatagent.intent.model.IntentResult;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.response.ChatResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 识别输出校验（设计 §4.3）：枚举 / 候选表 / 字段类型必须严格校验 */
class RecognitionClientTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private RecognitionClient client(String reply) {
        ChatModel model = mock(ChatModel.class);
        when(model.chat(anyList())).thenReturn(
                ChatResponse.builder().aiMessage(new AiMessage(reply)).build());
        return new RecognitionClient(model, mapper);
    }

    @Test
    @DisplayName("意图：合法 JSON（含 markdown 围栏）解析通过")
    void intentValid() {
        IntentResult result = client("```json\n{\"primary\":\"order\",\"related\":[\"goods\"]}\n```")
                .recognizeIntent("我上周买的加湿器漏水了");

        assertEquals("order", result.primary());
        assertEquals(List.of("goods"), result.related());
    }

    @Test
    @DisplayName("意图：primary 不在候选表 → 非法")
    void intentPrimaryOutOfCatalog() {
        assertThrows(IllegalArgumentException.class,
                () -> client("{\"primary\":\"refund\",\"related\":[]}").recognizeIntent("我要退款"));
    }

    @Test
    @DisplayName("意图：related 不能是 unknown / 不能重复 primary / 不能超过 2 个")
    void intentRelatedConstraints() {
        assertThrows(IllegalArgumentException.class,
                () -> client("{\"primary\":\"order\",\"related\":[\"unknown\"]}").recognizeIntent("x"));
        assertThrows(IllegalArgumentException.class,
                () -> client("{\"primary\":\"order\",\"related\":[\"order\"]}").recognizeIntent("x"));
        assertThrows(IllegalArgumentException.class,
                () -> client("{\"primary\":\"order\",\"related\":[\"goods\",\"ticket\",\"policy\"]}").recognizeIntent("x"));
        assertThrows(IllegalArgumentException.class,
                () -> client("{\"primary\":\"unknown\",\"related\":[\"order\"]}").recognizeIntent("x"));
    }

    @Test
    @DisplayName("意图：unknown + 空 related 合法")
    void intentUnknownAllowed() {
        IntentResult result = client("{\"primary\":\"unknown\",\"related\":[]}").recognizeIntent("今天天气怎么样");

        assertEquals("unknown", result.primary());
        assertTrue(result.related().isEmpty());
    }

    @Test
    @DisplayName("意图：非 JSON / 缺字段 → 非法")
    void intentNotJson() {
        assertThrows(IllegalArgumentException.class, () -> client("我觉得是查订单").recognizeIntent("x"));
        assertThrows(IllegalArgumentException.class, () -> client("{\"oops\":1}").recognizeIntent("x"));
    }

    @Test
    @DisplayName("澄清：布尔字段缺失 → 非法；true 但 question 为空 → 非法")
    void clarifyValidation() {
        ClarityResult ok = client("{\"needsClarification\":true,\"question\":\"请问订单号是多少？\"}").clarify("退货");
        assertTrue(ok.needsClarification());
        assertEquals("请问订单号是多少？", ok.question());

        ClarityResult no = client("{\"needsClarification\":false,\"question\":\"\"}").clarify("退货运费谁承担");
        assertFalse(no.needsClarification());

        assertThrows(IllegalArgumentException.class,
                () -> client("{\"needsClarification\":true,\"question\":\"  \"}").clarify("退货"));
        assertThrows(IllegalArgumentException.class,
                () -> client("{\"needsClarification\":\"yes\",\"question\":\"\"}").clarify("退货"));
    }

    @Test
    @DisplayName("情绪：三值之一合法；越界 / UNKNOWN → 非法")
    void emotionValidation() {
        assertEquals(Emotion.ANGRY, client("{\"emotion\":\"ANGRY\"}").emotion("太差了"));
        assertEquals(Emotion.NEUTRAL, client("{\"emotion\":\"NEUTRAL\"}").emotion("你好"));

        assertThrows(IllegalArgumentException.class, () -> client("{\"emotion\":\"HAPPY\"}").emotion("x"));
        assertThrows(IllegalArgumentException.class, () -> client("{\"emotion\":\"UNKNOWN\"}").emotion("x"));
    }
}
