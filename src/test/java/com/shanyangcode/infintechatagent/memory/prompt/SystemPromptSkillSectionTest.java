package com.shanyangcode.infintechatagent.memory.prompt;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shanyangcode.infintechatagent.intent.SkillCatalog;
import com.shanyangcode.infintechatagent.memory.TurnContext;
import com.shanyangcode.infintechatagent.memory.TurnContextHolder;
import com.shanyangcode.infintechatagent.memory.env.ClientEnv;
import com.shanyangcode.infintechatagent.persist.service.ProfileService;
import com.shanyangcode.infintechatagent.persist.service.SessionSummaryService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 系统提示词追加段（设计 §5.6）：有激活技能 / 情绪 ANGRY 才追加，无则不追加 */
class SystemPromptSkillSectionTest {

    private static SystemPromptAssembler assembler() {
        ProfileService profileService = mock(ProfileService.class);
        when(profileService.forPrompt(any())).thenReturn("");
        SessionSummaryService summaryService = mock(SessionSummaryService.class);
        when(summaryService.forPrompt(anyLong(), anyLong())).thenReturn("");
        return new SystemPromptAssembler(profileService, summaryService, new SkillCatalog(new ObjectMapper()));
    }

    private static TurnContext ctx(long userId, long sessionId) {
        return new TurnContext(userId, sessionId, ClientEnv.defaults(), 0, 1, System.currentTimeMillis());
    }

    @Test
    @DisplayName("有激活 skill → 追加【本轮技能】段与 SKILL.md 内容")
    void appendsSkillInstructions() {
        TurnContext ctx = ctx(1L, 200L);
        ctx.setActiveSkills(Set.of("order"));
        TurnContextHolder.set(ctx);
        try {
            String prompt = assembler().assemble("1:200");

            assertTrue(prompt.contains("【本轮技能：order】"));
            assertTrue(prompt.contains("listMyOrders"));
            assertTrue(prompt.contains("getOrder"));
        } finally {
            TurnContextHolder.clear("1:200");
        }
    }

    @Test
    @DisplayName("情绪 ANGRY → 追加安抚与建单优先级提示")
    void appendsUrgentSection() {
        TurnContext ctx = ctx(1L, 201L);
        ctx.setActiveSkills(Set.of("ticket"));
        ctx.setUrgent(true);
        TurnContextHolder.set(ctx);
        try {
            String prompt = assembler().assemble("1:201");

            assertTrue(prompt.contains("【本轮技能：ticket】"));
            assertTrue(prompt.contains("【用户情绪：ANGRY】"));
            assertTrue(prompt.contains("URGENT"));
        } finally {
            TurnContextHolder.clear("1:201");
        }
    }

    @Test
    @DisplayName("没有激活技能且非 ANGRY → 不追加，提示词与现状一致")
    void noSectionsWhenNothingActivated() {
        TurnContext ctx = ctx(1L, 202L);
        TurnContextHolder.set(ctx);
        try {
            String prompt = assembler().assemble("1:202");

            assertFalse(prompt.contains("【本轮技能"));
            assertFalse(prompt.contains("【用户情绪"));
            assertTrue(prompt.contains("拾语"));
        } finally {
            TurnContextHolder.clear("1:202");
        }
    }
}
