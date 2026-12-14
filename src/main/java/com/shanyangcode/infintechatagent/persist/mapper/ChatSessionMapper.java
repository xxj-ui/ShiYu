package com.shanyangcode.infintechatagent.persist.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.shanyangcode.infintechatagent.persist.dto.SummaryCandidate;
import com.shanyangcode.infintechatagent.persist.dto.TurnStart;
import com.shanyangcode.infintechatagent.persist.entity.ChatSessionEntity;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 会话汇总表 Mapper。
 */
public interface ChatSessionMapper extends BaseMapper<ChatSessionEntity> {

    /**
     * 确保会话行存在。窗口组装与轮号分配都依赖这一行，首次提问时必须先建出来。
     * 幂等：已存在时不改任何字段（不覆盖 timezone 等元数据）。
     */
    @Insert("""
            INSERT INTO chat_session (user_id, session_id)
            VALUES (#{userId}, #{sessionId})
            ON CONFLICT (user_id, session_id) DO NOTHING
            """)
    int ensureSession(@Param("userId") Long userId, @Param("sessionId") Long sessionId);

    /**
     * 轮开始：原子分配轮号、更新会话元数据，并返回冻结版本号。
     *
     * <p>{@code UPDATE ... RETURNING} 让"分配"与"读回"在同一条语句里完成，
     * 并发会话各自拿到不同轮号，不需要原来的 Redis 分布式锁。
     */
    @Select("""
            UPDATE chat_session
               SET next_turn_seq = next_turn_seq + 1,
                   last_active_at = now(),
                   timezone = #{timezone},
                   ui_lang = #{uiLang},
                   client_env = CAST(#{clientEnv} AS jsonb)
             WHERE user_id = #{userId}
               AND session_id = #{sessionId}
            RETURNING completed_turn AS version, next_turn_seq - 1 AS turn_no
            """)
    TurnStart beginTurn(@Param("userId") Long userId,
                        @Param("sessionId") Long sessionId,
                        @Param("timezone") String timezone,
                        @Param("uiLang") String uiLang,
                        @Param("clientEnv") String clientEnv);

    /**
     * 轮结束：把已完成轮数推进到本轮轮号。
     * 失败/取消的轮不调用本方法，所以版本号不会前进，历史窗口里也不会出现半截轮。
     */
    @Update("""
            UPDATE chat_session
               SET completed_turn = #{turnNo},
                   last_active_at = now()
             WHERE user_id = #{userId}
               AND session_id = #{sessionId}
            """)
    int completeTurn(@Param("userId") Long userId,
                     @Param("sessionId") Long sessionId,
                     @Param("turnNo") int turnNo);

    /**
     * 会话维度 upsert：首次插入，之后每次更新活跃时间并累加消息数。
     *
     * <p>只在 {@code chatMessageMapper.insertIgnore()} 返回 1（真的插入了新消息）时调用，
     * 重复投递不会把 message_count 加两次。
     */
    @Insert("""
            INSERT INTO chat_session (user_id, session_id, message_count)
            VALUES (#{userId}, #{sessionId}, 1)
            ON CONFLICT (user_id, session_id)
            DO UPDATE SET last_active_at = now(),
                          message_count = chat_session.message_count + 1
            """)
    int upsertCount(@Param("userId") Long userId, @Param("sessionId") Long sessionId);

    /** 列出某用户的会话，按最近活跃倒序 */
    @Select("""
            SELECT id, user_id, session_id, first_seen_at, last_active_at, message_count, summary
            FROM chat_session
            WHERE user_id = #{userId}
            ORDER BY last_active_at DESC
            LIMIT #{limit}
            """)
    List<ChatSessionEntity> selectByUser(@Param("userId") Long userId, @Param("limit") int limit);

    /** 压缩后的摘要写回会话（跨 Redis TTL 长期保留） */
    @Update("""
            UPDATE chat_session
            SET summary = #{summary}, last_active_at = now()
            WHERE user_id = #{userId} AND session_id = #{sessionId}
            """)
    int updateSummary(@Param("userId") Long userId,
                      @Param("sessionId") Long sessionId,
                      @Param("summary") String summary);

    // ==================== 长期记忆：会话摘要 ====================

    /**
     * 摘要候选：满足"距上次摘要 ≥ N 轮"或"空闲 ≥ M 分钟"，且只处理最近 activeDays 天内活跃的会话。
     *
     * <p>两个触发条件对 SQL 是或关系，具体走哪条由 Job 侧判断；这里只负责把候选捞出来。
     * {@code completed_turn > summary_updated_turn} 是空转保护：没有新轮次就不重复调模型。
     *
     * <p>只取 {@code PENDING}：{@code FAILED} 是终态（累计失败已达到 maxAttempts），
     * 再捞出来就等于每分钟白烧一次模型调用。中间失败（attempts 未到上限）由 failSummary
     * 退回 {@code PENDING}，仍会被正常重试。
     */
    @Select("""
            SELECT user_id, session_id, completed_turn, summary_updated_turn,
                   summary_revision, last_active_at
            FROM chat_session
            WHERE last_active_at > now() - make_interval(days => #{activeDays})
              AND completed_turn > summary_updated_turn
              AND summary_status = 'PENDING'
              AND ( completed_turn - summary_updated_turn >= #{turnsThreshold}
                    OR last_active_at < now() - make_interval(mins => #{idleMinutes}) )
            ORDER BY last_active_at ASC
            LIMIT #{limit}
            """)
    List<SummaryCandidate> selectSummaryCandidates(@Param("activeDays") int activeDays,
                                                   @Param("idleMinutes") int idleMinutes,
                                                   @Param("turnsThreshold") int turnsThreshold,
                                                   @Param("limit") int limit);

    /**
     * 领取一个会话：PENDING/FAILED → RUNNING。
     * 返回 1 才算领到，多实例或重入时自然互斥。
     */
    @Update("""
            UPDATE chat_session
            SET summary_status = 'RUNNING', summary_updated_at = now()
            WHERE user_id = #{userId} AND session_id = #{sessionId}
              AND summary_status IN ('PENDING', 'FAILED')
            """)
    int claimSummary(@Param("userId") Long userId, @Param("sessionId") Long sessionId);

    /** 回收卡死的 RUNNING（进程崩了 / 线程被杀），退回 PENDING 等下一轮扫描 */
    @Update("""
            UPDATE chat_session
            SET summary_status = 'PENDING'
            WHERE summary_status = 'RUNNING'
              AND summary_updated_at < now() - make_interval(mins => #{stuckMinutes})
            """)
    int recoverStuckSummaries(@Param("stuckMinutes") int stuckMinutes);

    /** 摘要写回：覆盖内容、推进覆盖轮次、revision+1、清空失败计数 */
    @Update("""
            UPDATE chat_session
            SET summary = #{summary},
                summary_updated_turn = #{throughTurn},
                summary_revision = summary_revision + 1,
                summary_status = 'READY',
                summary_updated_at = now(),
                summary_attempts = 0
            WHERE user_id = #{userId} AND session_id = #{sessionId}
            """)
    int finishSummary(@Param("userId") Long userId,
                      @Param("sessionId") Long sessionId,
                      @Param("summary") String summary,
                      @Param("throughTurn") int throughTurn);

    /** 摘要生成失败：累计次数，达到上限置 FAILED 不再自动重试；旧摘要原样保留 */
    @Update("""
            UPDATE chat_session
            SET summary_attempts = summary_attempts + 1,
                summary_status = CASE WHEN summary_attempts + 1 >= #{maxAttempts}
                                      THEN 'FAILED' ELSE 'PENDING' END,
                summary_updated_at = now()
            WHERE user_id = #{userId} AND session_id = #{sessionId}
            """)
    int failSummary(@Param("userId") Long userId,
                    @Param("sessionId") Long sessionId,
                    @Param("maxAttempts") int maxAttempts);

    /** 读摘要与覆盖轮次，供提示词注入判断 */
    @Select("""
            SELECT summary, summary_updated_turn, summary_status,
                   summary_revision, summary_attempts, summary_updated_at
            FROM chat_session
            WHERE user_id = #{userId} AND session_id = #{sessionId}
            """)
    ChatSessionEntity selectSummaryState(@Param("userId") Long userId,
                                         @Param("sessionId") Long sessionId);
}
