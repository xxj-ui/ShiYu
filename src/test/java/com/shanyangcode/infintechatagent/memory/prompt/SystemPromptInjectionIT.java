package com.shanyangcode.infintechatagent.memory.prompt;

import com.shanyangcode.infintechatagent.persist.mapper.UserProfileMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 提示词注入链路真库验证：把库里已有的提要/档案拼进 system。
 *
 * <p>依赖 {@code session 7101} 由手工种子数据生成过摘要（本次验证的输入）：
 * 20 轮 Redis 缓存击穿/雪崩的问答。会话不存在时跳过断言（不制造假绿）。
 */
@Tag("integration")
@SpringBootTest
class SystemPromptInjectionIT {

    private static final long USER_ID = 1L;
    private static final long SESSION_ID = 7101L;

    @Autowired
    private SystemPromptAssembler systemPromptAssembler;

    @Autowired
    private UserProfileMapper userProfileMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM user_profile WHERE user_id = ? AND kind = ?", USER_ID, "测试岗位目标");
    }

    private boolean summaryReady() {
        Integer n = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM chat_session WHERE user_id = ? AND session_id = ? AND summary IS NOT NULL",
                Integer.class, USER_ID, SESSION_ID);
        return n != null && n > 0;
    }

    @Test
    @DisplayName("有摘要的会话：system 里出现提要段且内容来自库")
    void injectsSummary() {
        assertTrue(summaryReady(), "前置条件：session 7101 应已有摘要（先跑一遍摘要任务）");

        String prompt = systemPromptAssembler.assemble(USER_ID + ":" + SESSION_ID);

        assertTrue(prompt.contains("[本会话提要]"), "缺提要段");
        assertTrue(prompt.contains("缓存击穿") || prompt.contains("雪崩"), "提要内容没进 system");
        assertTrue(prompt.contains("以历史消息原文为准"), "缺固定声明");
    }

    @Test
    @DisplayName("有档案的会话：system 里出现档案段")
    void injectsProfile() {
        jdbcTemplate.update("DELETE FROM user_profile WHERE user_id = ? AND kind = ?", USER_ID, "测试岗位目标");
        userProfileMapper.upsert(USER_ID, "测试岗位目标", "Java 后端（注入验证）", UUID.randomUUID());

        String prompt = systemPromptAssembler.assemble(USER_ID + ":" + SESSION_ID);

        assertTrue(prompt.contains("[用户档案]"), "缺档案段");
        assertTrue(prompt.contains("Java 后端（注入验证）"), "档案内容没进 system");
    }

    @Test
    @DisplayName("无关会话：既不注入别人的提要也不报错")
    void noSummaryForOtherSession() {
        String prompt = systemPromptAssembler.assemble(USER_ID + ":999999");

        assertFalse(prompt.contains("[本会话提要]"), "不该注入别的会话提要");
    }
}
