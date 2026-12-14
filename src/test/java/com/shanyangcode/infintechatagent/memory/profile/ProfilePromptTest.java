package com.shanyangcode.infintechatagent.memory.profile;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 档案段渲染单测：条数与字数双上限、超出标注省略条数、空列表不产生空标题。
 */
class ProfilePromptTest {

    private static List<ProfilePrompt.Entry> entries(int count) {
        List<ProfilePrompt.Entry> list = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            list.add(new ProfilePrompt.Entry("职业", "内容" + i));
        }
        return list;
    }

    @Test
    @DisplayName("预算内全部渲染")
    void rendersAllWithinBudget() {
        ProfilePrompt.Rendered result = ProfilePrompt.render(entries(3), 12, 300);

        assertTrue(result.text().startsWith("[用户档案]"));
        assertEquals(3, result.included());
        assertEquals(0, result.omitted());
        assertTrue(result.text().contains("- 职业：内容1"));
    }

    @Test
    @DisplayName("条数超上限：按新→旧保留，并注明省略条数")
    void trimsByItemCount() {
        ProfilePrompt.Rendered result = ProfilePrompt.render(entries(15), 12, 10000);

        assertEquals(12, result.included());
        assertEquals(3, result.omitted());
        assertTrue(result.text().contains("另有 3 条已省略"));
    }

    @Test
    @DisplayName("字数超上限：即使条数没到也停")
    void trimsByChars() {
        List<ProfilePrompt.Entry> list = List.of(
                new ProfilePrompt.Entry("技术栈", "a".repeat(50)),
                new ProfilePrompt.Entry("技术栈", "b".repeat(50)),
                new ProfilePrompt.Entry("技术栈", "c".repeat(50)));

        ProfilePrompt.Rendered result = ProfilePrompt.render(list, 12, 70);

        assertEquals(1, result.included());
        assertEquals(2, result.omitted());
    }

    @Test
    @DisplayName("空列表返回空串，不出现空标题")
    void emptyListProducesNothing() {
        ProfilePrompt.Rendered result = ProfilePrompt.render(List.of(), 12, 300);

        assertFalse(result.hasContent());
        assertEquals("", result.text());
    }
}
