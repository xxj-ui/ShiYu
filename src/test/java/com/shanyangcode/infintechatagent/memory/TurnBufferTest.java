package com.shanyangcode.infintechatagent.memory;

import com.shanyangcode.infintechatagent.persist.dto.ChatMessageEvent;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 轮内缓冲单测：序号规则、轮开始/轮末拆两次写、工具行与占位符。
 * 对应 openspec "成功轮在结束处统一提交" 与 design D5/D6。
 */
class TurnBufferTest {

    private static final long EPOCH = 1_767_000_000_000L;
    private static final long BASE = EPOCH * 1000L;

    private static TurnBuffer buffer() {
        return new TurnBuffer(1L, 100L, 1, EPOCH, UUID::randomUUID);
    }

    @Test
    @DisplayName("轮开始只写 user，序号 = 毫秒*1000 + 1")
    void startEventCarriesUser() {
        TurnBuffer buffer = buffer();
        buffer.add(UserMessage.from("mysql 索引有哪些分类"));

        ChatMessageEvent event = buffer.startEvent();

        assertEquals("user", event.role());
        assertEquals("mysql 索引有哪些分类", event.content());
        assertEquals(BASE + 1, event.seq());
        assertEquals(100L, event.sessionId());
        assertNull(event.toolCalls());
    }

    @Test
    @DisplayName("轮末只 flush ai 与 tool，user 不再重复写")
    void flushSkipsUser() {
        TurnBuffer buffer = buffer();
        buffer.add(UserMessage.from("问题"));
        buffer.add(AiMessage.from("回答"));

        List<ChatMessageEvent> events = buffer.flushEvents();

        assertEquals(1, events.size());
        assertEquals("ai", events.get(0).role());
        assertEquals(BASE + 2, events.get(0).seq());
    }

    @Test
    @DisplayName("整轮序号单调递增且互不相同")
    void seqIsMonotonicWithinTurn() {
        TurnBuffer buffer = buffer();
        buffer.add(UserMessage.from("问题"));
        buffer.add(AiMessage.from("先查一下"));
        buffer.add(ToolExecutionResultMessage.from("call_1", "ragTool", "检索结果"));
        buffer.add(AiMessage.from("最终回答"));

        List<ChatMessageEvent> events = buffer.flushEvents();

        assertEquals(3, events.size());
        long previous = buffer.startEvent().seq();
        for (ChatMessageEvent event : events) {
            assertTrue(event.seq() > previous, "序号必须严格递增");
            previous = event.seq();
        }
        assertEquals(BASE + 4, events.get(2).seq());
    }

    @Test
    @DisplayName("带工具调用的 ai 行：文本占位 + tool_calls 落库")
    void aiWithToolCallsStoresPayload() {
        TurnBuffer buffer = buffer();
        buffer.add(UserMessage.from("问题"));
        buffer.add(AiMessage.builder()
                .toolExecutionRequests(List.of(ToolExecutionRequest.builder()
                        .id("call_1").name("ragTool").arguments("{\"query\":\"mysql 索引\"}").build()))
                .build());

        ChatMessageEvent event = buffer.flushEvents().get(0);

        assertEquals("ai", event.role());
        assertEquals(TurnBuffer.TOOL_CALL_PLACEHOLDER, event.content());
        assertNotNull(event.toolCalls());
        assertTrue(event.toolCalls().contains("ragTool"));
        assertTrue(event.toolCalls().contains("call_1"));
    }

    @Test
    @DisplayName("SystemMessage 不入库")
    void systemMessageSkipped() {
        TurnBuffer buffer = buffer();
        buffer.add(UserMessage.from("问题"));
        buffer.add(SystemMessage.from("历史对话摘要: xxx"));
        buffer.add(AiMessage.from("回答"));

        List<ChatMessageEvent> events = buffer.flushEvents();

        assertEquals(1, events.size());
        assertEquals("ai", events.get(0).role());
    }

    @Test
    @DisplayName("首条不是 user 且无 user 时轮开始直接报错，不静默丢数据")
    void startEventRequiresUser() {
        TurnBuffer buffer = buffer();
        buffer.add(AiMessage.from("没有提问的回答"));

        assertThrows(IllegalStateException.class, buffer::startEvent);
    }

    @Test
    @DisplayName("框架把 SystemMessage 放在最前时，提问按第一条 user 定位")
    void startEventLocatesUserAfterSystemMessage() {
        TurnBuffer buffer = buffer();
        buffer.add(SystemMessage.from("你是 ByteCoach"));
        buffer.add(UserMessage.from("问题"));
        buffer.add(AiMessage.from("回答"));

        ChatMessageEvent userEvent = buffer.startEvent();
        List<ChatMessageEvent> events = buffer.flushEvents();

        assertEquals("user", userEvent.role());
        assertEquals("问题", userEvent.content());
        assertEquals(1, events.size());
        assertEquals("ai", events.get(0).role());
    }

    @Test
    @DisplayName("空缓冲的轮末 flush 返回空列表")
    void flushEmptyTurn() {
        assertTrue(buffer().flushEvents().isEmpty());
    }
}
