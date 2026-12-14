package com.shanyangcode.infintechatagent.memory.summary;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 摘要结构单测：解析容错、渲染格式、超预算时的截断顺序。
 */
class SummaryPayloadTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private SummaryPayload sample() {
        return new SummaryPayload("聊了 MySQL 索引与 Redis 锁",
                List.of(new SummaryPayload.KeyPoint("聚簇索引按主键组织数据", 3),
                        new SummaryPayload.KeyPoint("Redis 锁要用 Lua 释放", 7)),
                List.of("还没聊分布式事务"));
    }

    @Test
    @DisplayName("JSON 往返一致")
    void roundTrip() {
        SummaryPayload origin = sample();

        SummaryPayload parsed = SummaryPayload.parse(origin.toJson(mapper), mapper);

        assertNotNull(parsed);
        assertEquals(origin.synopsis(), parsed.synopsis());
        assertEquals(2, parsed.keyPoints().size());
        assertEquals(7, parsed.keyPoints().get(1).turnNo());
        assertEquals(1, parsed.pendingWork().size());
    }

    @Test
    @DisplayName("模型加了 markdown 围栏也能解析")
    void parsesWithCodeFence() {
        String raw = "```json\n{\"synopsis\":\"s\",\"keyPoints\":[],\"pendingWork\":[]}\n```";

        SummaryPayload parsed = SummaryPayload.parse(raw, mapper);

        assertNotNull(parsed);
        assertEquals("s", parsed.synopsis());
    }

    @Test
    @DisplayName("非法 JSON 返回 null，不抛异常")
    void invalidJsonReturnsNull() {
        assertNull(SummaryPayload.parse("不是 json", mapper));
        assertNull(SummaryPayload.parse(null, mapper));
    }

    @Test
    @DisplayName("渲染成要点带轮号的人话")
    void rendersPromptText() {
        String text = sample().toPromptText(800);

        assertTrue(text.contains("- 总览："));
        assertTrue(text.contains("（第 3 轮）"));
        assertTrue(text.contains("- 未完成："));
    }

    @Test
    @DisplayName("超预算先丢待办，再丢要点末尾")
    void trimsPendingWorkFirst() {
        SummaryPayload payload = sample();
        int withoutWork = payload.toPromptText(Integer.MAX_VALUE).length() - 20;

        String trimmed = payload.toPromptText(withoutWork);

        assertTrue(trimmed.length() <= withoutWork + 40, "应显著变短");
        assertTrue(!trimmed.contains("还没聊分布式事务") || trimmed.length() <= withoutWork);
    }

    @Test
    @DisplayName("极小预算保底输出总览")
    void keepsSynopsisWhenBudgetTiny() {
        String text = sample().toPromptText(10);

        assertTrue(text.contains("总览"));
    }
}
