package com.shanyangcode.infintechatagent.model.dto;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 请求体契约单测：新增的 timezone 是可选字段，缺了不能报错（老客户端、curl、插件都会缺）。
 */
class ChatRequestJsonTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    @DisplayName("带 timezone 时正常反序列化")
    void parsesTimezone() throws Exception {
        ChatRequest request = mapper.readValue(
                "{\"sessionId\":1,\"userId\":2,\"prompt\":\"你好\",\"timezone\":\"Asia/Shanghai\"}",
                ChatRequest.class);

        assertEquals(1L, request.getSessionId());
        assertEquals(2L, request.getUserId());
        assertEquals("你好", request.getPrompt());
        assertEquals("Asia/Shanghai", request.getTimezone());
    }

    @Test
    @DisplayName("缺 timezone 时为 null，不抛异常")
    void missingTimezoneIsNull() throws Exception {
        ChatRequest request = mapper.readValue(
                "{\"sessionId\":1,\"userId\":2,\"prompt\":\"你好\"}", ChatRequest.class);

        assertNull(request.getTimezone());
    }

    @Test
    @DisplayName("多余字段不影响解析（前端版本快于后端时也能跑）")
    void unknownFieldIgnoredByBootMapper() throws Exception {
        ObjectMapper lenient = new ObjectMapper()
                .configure(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

        ChatRequest request = lenient.readValue(
                "{\"sessionId\":1,\"userId\":2,\"prompt\":\"你好\",\"futureField\":123}", ChatRequest.class);

        assertEquals("你好", request.getPrompt());
    }
}
