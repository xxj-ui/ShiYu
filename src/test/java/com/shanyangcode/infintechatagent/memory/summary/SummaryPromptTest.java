package com.shanyangcode.infintechatagent.memory.summary;

import com.shanyangcode.infintechatagent.persist.entity.ChatMessageEntity;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 摘要输入拼装单测：只含 user/ai、带轮号标题、旧提要参与整合。
 */
class SummaryPromptTest {

    private static ChatMessageEntity message(int turnNo, String role, String content) {
        ChatMessageEntity entity = new ChatMessageEntity();
        entity.setTurnNo(turnNo);
        entity.setRole(role);
        entity.setContent(content);
        return entity;
    }

    @Test
    @DisplayName("按轮分组渲染，用户与助手都带前缀")
    void rendersTurns() {
        String prompt = SummaryPrompt.build(null, List.of(
                message(1, "user", "mysql 索引有哪些"),
                message(1, "ai", "聚簇索引和非聚簇索引"),
                message(2, "user", "那 Redis 锁呢"),
                message(2, "ai", "用 SET NX + Lua 释放")));

        assertTrue(prompt.contains("### 第 1 轮"));
        assertTrue(prompt.contains("用户：mysql 索引有哪些"));
        assertTrue(prompt.contains("助手：聚簇索引和非聚簇索引"));
        assertTrue(prompt.contains("### 第 2 轮"));
    }

    @Test
    @DisplayName("没有旧提要时明确说明是首份")
    void marksFirstSummary() {
        String prompt = SummaryPrompt.build(null, List.of(message(1, "user", "你好")));

        assertTrue(prompt.contains("无（这是第一份提要"));
    }

    @Test
    @DisplayName("有旧提要时把它带进输入用于整合")
    void includesExistingSummary() {
        String prompt = SummaryPrompt.build("- 总览：之前聊过索引", List.of(message(9, "user", "继续")));

        assertTrue(prompt.contains("之前聊过索引"));
    }

    @Test
    @DisplayName("工具行与空内容不进入摘要输入")
    void skipsToolRowsAndBlankContent() {
        String prompt = SummaryPrompt.build(null, List.of(
                message(1, "user", "查一下索引"),
                message(1, "tool", "【来源：MYSQL数据库.md】聚簇索引……"),
                message(1, "ai", "   ")));

        assertFalse(prompt.contains("【来源"));
        assertFalse(prompt.contains("助手："));
    }

    @Test
    @DisplayName("提示词包含结构与轮号约束")
    void containsHardConstraints() {
        String prompt = SummaryPrompt.build(null, List.of(message(1, "user", "你好")));

        assertTrue(prompt.contains("turnNo"));
        assertTrue(prompt.contains("只输出 JSON"));
    }
}
