package com.shanyangcode.infintechatagent.memory.prompt;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 系统提示词拼装单测：固定 base + 档案段 + 提要段，空段不产生空标题。
 */
class SystemPromptAssemblerTest {

    private static final String BASE = "你是 ByteCoach";

    @Test
    @DisplayName("三段齐全时按 base → 档案 → 提要 顺序拼接")
    void composesThreeSegments() {
        String prompt = SystemPromptAssembler.compose(BASE, "[用户档案]\n- 职业：Java 后端", "以下是本会话早前内容的提要");

        assertTrue(prompt.startsWith(BASE));
        int profileAt = prompt.indexOf("[用户档案]");
        int summaryAt = prompt.indexOf("[本会话提要]");
        assertTrue(profileAt > 0 && summaryAt > profileAt, "档案段必须在提要段之前");
        assertTrue(prompt.contains("以下是本会话早前内容的提要"));
    }

    @Test
    @DisplayName("没有档案时不出现档案段")
    void omitsEmptyProfile() {
        String prompt = SystemPromptAssembler.compose(BASE, "", "提要内容");

        assertFalse(prompt.contains("[用户档案]"));
        assertTrue(prompt.contains("[本会话提要]"));
    }

    @Test
    @DisplayName("没有提要时不出现提要段")
    void omitsEmptySummary() {
        String prompt = SystemPromptAssembler.compose(BASE, "[用户档案]\n- 职业：Java 后端", null);

        assertTrue(prompt.contains("[用户档案]"));
        assertFalse(prompt.contains("[本会话提要]"));
    }

    @Test
    @DisplayName("两段都为空时只剩 base")
    void keepsBaseOnly() {
        String prompt = SystemPromptAssembler.compose(BASE, null, "   ");

        assertEquals(BASE, prompt);
    }
}
