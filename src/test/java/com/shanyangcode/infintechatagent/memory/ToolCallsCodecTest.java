package com.shanyangcode.infintechatagent.memory;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 工具调用编解码单测。tool_calls 只落库不回放，但落库格式错了以后就没法做审计与评测。
 */
class ToolCallsCodecTest {

    private static ToolExecutionRequest request(String id, String name, String args) {
        return ToolExecutionRequest.builder().id(id).name(name).arguments(args).build();
    }

    @Test
    @DisplayName("无工具调用时存 null，不存空数组")
    void encodeEmptyReturnsNull() {
        assertNull(ToolCallsCodec.encode(null));
        assertNull(ToolCallsCodec.encode(List.of()));
    }

    @Test
    @DisplayName("编码后再解码字段保持一致")
    void roundTrip() {
        String json = ToolCallsCodec.encode(List.of(
                request("call_1", "ragTool", "{\"query\":\"redis 分布式锁\"}"),
                request("call_2", "emailTool", "{\"subject\":\"面经\"}")));

        List<ToolCallsCodec.Call> calls = ToolCallsCodec.decode(json);

        assertEquals(2, calls.size());
        assertEquals("call_1", calls.get(0).id());
        assertEquals("ragTool", calls.get(0).name());
        assertTrue(calls.get(0).arguments().contains("redis"));
        assertEquals("call_2", calls.get(1).id());
    }

    @Test
    @DisplayName("内容损坏返回空列表，不抛异常（审计字段不能拖垮窗口组装）")
    void decodeCorruptedReturnsEmpty() {
        assertTrue(ToolCallsCodec.decode(null).isEmpty());
        assertTrue(ToolCallsCodec.decode("").isEmpty());
        assertTrue(ToolCallsCodec.decode("not-json").isEmpty());
        assertTrue(ToolCallsCodec.decode("{\"id\":\"call_1\"}").isEmpty(), "对象不是数组，应判为损坏");
    }

    @Test
    @DisplayName("hasToolCalls 用于窗口组装时跳过带工具调用的 ai 行")
    void hasToolCalls() {
        assertFalse(ToolCallsCodec.hasToolCalls(null));
        assertFalse(ToolCallsCodec.hasToolCalls("[]"));
        assertTrue(ToolCallsCodec.hasToolCalls(
                ToolCallsCodec.encode(List.of(request("call_1", "ragTool", "{}")))));
    }
}
