package com.shanyangcode.infintechatagent.persist;

import com.shanyangcode.infintechatagent.persist.dto.SummaryCandidate;
import com.shanyangcode.infintechatagent.persist.entity.ChatSessionEntity;
import com.shanyangcode.infintechatagent.persist.entity.UserProfileEntity;
import com.shanyangcode.infintechatagent.persist.mapper.ChatMessageMapper;
import com.shanyangcode.infintechatagent.persist.mapper.ChatSessionMapper;
import com.shanyangcode.infintechatagent.persist.mapper.UserProfileMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 长期记忆的两条 SQL 链路真库验证（需要 PG + Redis + .env）：
 * 摘要候选筛选 / 领取 / 写回，以及档案卡覆盖写的 revision 递增。
 *
 * <p>标了 integration：CI 默认跳过（没有数据库），本地中间件起着时手工跑：
 * {@code mvn -Dtest=LongTermMemoryRepositoryIT test -DexcludedGroups=}
 */
@Tag("integration")
@SpringBootTest
class LongTermMemoryRepositoryIT {

    private static final long USER_ID = 900_001L;
    private static final long SESSION_ID = 900_002L;

    @Autowired
    private ChatSessionMapper chatSessionMapper;

    @Autowired
    private ChatMessageMapper chatMessageMapper;

    @Autowired
    private UserProfileMapper userProfileMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private com.shanyangcode.infintechatagent.persist.service.ProfileService profileService;

    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM chat_session WHERE user_id = ?", USER_ID);
        jdbcTemplate.update("DELETE FROM user_profile WHERE user_id = ?", USER_ID);
    }

    private void insertIdleSession() {
        jdbcTemplate.update("""
                INSERT INTO chat_session (user_id, session_id, completed_turn, summary_updated_turn,
                                          summary_status, last_active_at)
                VALUES (?, ?, 25, 0, 'PENDING', now() - interval '31 minutes')
                ON CONFLICT (user_id, session_id) DO UPDATE
                   SET completed_turn = 25, summary_updated_turn = 0,
                       summary_status = 'PENDING', last_active_at = now() - interval '31 minutes'
                """, USER_ID, SESSION_ID);
    }

    @Test
    @DisplayName("空闲会话进入候选，领取后不会被二次领取，写回后状态变 READY")
    void summaryLifecycle() {
        insertIdleSession();

        List<SummaryCandidate> candidates = chatSessionMapper.selectSummaryCandidates(7, 30, 20, 50);
        SummaryCandidate mine = candidates.stream()
                .filter(c -> SESSION_ID == c.getSessionId())
                .findFirst()
                .orElseThrow(() -> new AssertionError("空闲会话应进入候选"));
        assertEquals(25, mine.getCompletedTurn());
        assertEquals(25, mine.pendingTurns());

        assertEquals(1, chatSessionMapper.claimSummary(USER_ID, SESSION_ID), "第一次领取应成功");
        assertEquals(0, chatSessionMapper.claimSummary(USER_ID, SESSION_ID), "RUNNING 状态不能再被领取");

        assertEquals(1, chatSessionMapper.finishSummary(USER_ID, SESSION_ID,
                "{\"synopsis\":\"聊了索引\",\"keyPoints\":[{\"text\":\"聚簇索引\",\"turnNo\":3}],\"pendingWork\":[]}", 25));

        ChatSessionEntity state = chatSessionMapper.selectSummaryState(USER_ID, SESSION_ID);
        assertNotNull(state);
        assertTrue(state.getSummary().contains("聚簇索引"));
        assertEquals(25, state.getSummaryUpdatedTurn());
        assertEquals("READY", state.getSummaryStatus());
        assertEquals(1, state.getSummaryRevision());

        // 已覆盖全部轮次后不再进入候选（空转保护）
        List<SummaryCandidate> after = chatSessionMapper.selectSummaryCandidates(7, 30, 20, 50);
        assertTrue(after.stream().noneMatch(c -> SESSION_ID == c.getSessionId()));
    }

    @Test
    @DisplayName("某轮区间只取 user/ai，工具行被排除")
    void selectTurnRangeSkipsToolRows() {
        insertIdleSession();
        jdbcTemplate.update("DELETE FROM chat_message WHERE user_id = ?", USER_ID);
        long base = System.currentTimeMillis() * 1000;

        jdbcTemplate.update("""
                INSERT INTO chat_message (message_id, user_id, session_id, turn_no, seq, role, content)
                VALUES (CAST(? AS uuid), ?, ?, 1, ?, 'user', '第 1 轮提问'),
                       (CAST(? AS uuid), ?, ?, 1, ?, 'ai', '第 1 轮回答'),
                       (CAST(? AS uuid), ?, ?, 1, ?, 'tool', '工具返回'),
                       (CAST(? AS uuid), ?, ?, 2, ?, 'user', '第 2 轮提问')
                """,
                UUID.randomUUID().toString(), USER_ID, SESSION_ID, base + 1,
                UUID.randomUUID().toString(), USER_ID, SESSION_ID, base + 2,
                UUID.randomUUID().toString(), USER_ID, SESSION_ID, base + 3,
                UUID.randomUUID().toString(), USER_ID, SESSION_ID, base + 4);

        var rows = chatMessageMapper.selectTurnRange(USER_ID, SESSION_ID, 0, 2);

        assertEquals(3, rows.size(), "应为 user + ai + user 三条，tool 行被排除");
        assertTrue(rows.stream().noneMatch(r -> "tool".equalsIgnoreCase(r.getRole())));
        assertTrue(rows.stream().allMatch(r -> r.getTurnNo() != null));

        jdbcTemplate.update("DELETE FROM chat_message WHERE user_id = ?", USER_ID);
    }

    @Test
    @DisplayName("FAILED 是终态不再进候选；中间失败仍会被重试")
    void failedIsTerminal() {
        long pending = SESSION_ID + 10;
        long midFail = SESSION_ID + 11;
        long failed = SESSION_ID + 12;
        String seed = """
                INSERT INTO chat_session (user_id, session_id, completed_turn, summary_updated_turn,
                                          summary_status, summary_attempts, last_active_at)
                VALUES (?, ?, 25, 0, ?, ?, now() - interval '6 days')
                """;
        jdbcTemplate.update(seed, USER_ID, pending, "PENDING", 0);
        jdbcTemplate.update(seed, USER_ID, midFail, "PENDING", 2);
        jdbcTemplate.update(seed, USER_ID, failed, "FAILED", 3);

        List<SummaryCandidate> candidates = chatSessionMapper.selectSummaryCandidates(7, 30, 20, 200);
        var ids = candidates.stream()
                .filter(c -> c.getUserId() == USER_ID)
                .map(SummaryCandidate::getSessionId)
                .toList();

        assertTrue(ids.contains(pending), "PENDING 应在候选里");
        assertTrue(ids.contains(midFail), "中间失败（attempts=2）应继续重试");
        assertTrue(!ids.contains(failed), "FAILED（attempts=3）不该再进候选");
    }

    @Test
    @DisplayName("手机号走真实服务也是拒绝：库里不留行")
    void profileGuardRejectsPhone() {
        jdbcTemplate.update("DELETE FROM user_profile WHERE user_id = ?", USER_ID);

        var result = profileService.save(USER_ID, "职业", "手机号 13812345678", UUID.randomUUID());

        assertTrue(!result.ok(), "带手机号应被后端拒绝");
        assertEquals(0, userProfileMapper.selectByUser(USER_ID).size(), "拒绝后库里不应留行");
        assertTrue(result.message().contains("手机号"), "拒绝原因应指明命中了什么");
    }

    @Test
    @DisplayName("档案卡覆盖写：kind 归并到一行，revision 递增")
    void profileUpsertIncrementsRevision() {
        jdbcTemplate.update("DELETE FROM user_profile WHERE user_id = ?", USER_ID);

        userProfileMapper.upsert(USER_ID, "职业", "Java 后端", UUID.randomUUID());
        userProfileMapper.upsert(USER_ID, "职业", "Java 后端 + RAG", UUID.randomUUID());

        List<UserProfileEntity> rows = userProfileMapper.selectByUser(USER_ID);
        assertEquals(1, rows.size(), "同 kind 只应有一行");
        assertEquals("Java 后端 + RAG", rows.get(0).getContent());
        assertEquals(2, rows.get(0).getRevision());
        assertNotNull(rows.get(0).getUpdatedAt());
    }
}
