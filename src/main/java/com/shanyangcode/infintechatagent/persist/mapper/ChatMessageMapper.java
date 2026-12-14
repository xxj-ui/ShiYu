package com.shanyangcode.infintechatagent.persist.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.shanyangcode.infintechatagent.persist.dto.ChatMessageEvent;
import com.shanyangcode.infintechatagent.persist.entity.ChatMessageEntity;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 消息表 Mapper。
 *
 * <p>三个查询全部手写 SQL：游标分页、ILIKE、ORDER BY seq DESC 都超出 MP 自动生成的范围，
 * 分页插件（LIMIT/OFFSET）与本方案的设计冲突，见文档 7.4。
 */
public interface ChatMessageMapper extends BaseMapper<ChatMessageEntity> {

    /**
     * 幂等写入。重复执行返回 0，不抛异常。
     *
     * <p>不用 MP 的 saveOrUpdate：它是"先 select 再 insert/update"，两步之间无原子性，
     * 并发下会双双 select 不到、双双 insert，最后靠主键冲突抛异常。
     * {@code ON CONFLICT DO NOTHING} 是数据库层原子操作。
     */
    @Insert("""
            INSERT INTO chat_message
                (message_id, user_id, session_id, turn_no, seq, role, content, token_count, tool_calls)
            VALUES
                (CAST(#{messageId} AS uuid), #{userId}, #{sessionId}, #{turnNo}, #{seq}, #{role}, #{content}, #{tokenCount},
                 CAST(#{toolCalls} AS jsonb))
            ON CONFLICT (message_id) DO NOTHING
            """)
    int insertIgnore(ChatMessageEvent event);

    /**
     * 取某会话最近 N 条消息（seq 倒序），供窗口组装使用。
     * 只按 session_id 查会越权，所以必须带 user_id。
     */
    @Select("""
            SELECT message_id, user_id, session_id, seq, role, content, token_count,
                   tool_calls::text AS tool_calls, created_at
            FROM chat_message
            WHERE user_id = #{userId}
              AND session_id = #{sessionId}
            ORDER BY seq DESC
            LIMIT #{limit}
            """)
    List<ChatMessageEntity> selectRecent(@Param("userId") Long userId,
                                         @Param("sessionId") Long sessionId,
                                         @Param("limit") int limit);

    /**
     * 游标分页查会话历史：seq 递减，取 beforeSeq 之前的一批。
     * 带上 user_id 是为了防越权（只按 sessionId 查，任何人改个 id 就能看别人的记录）。
     */
    @Select("""
            SELECT message_id, user_id, session_id, seq, role, content, token_count, created_at
            FROM chat_message
            WHERE user_id = #{userId}
              AND session_id = #{sessionId}
              AND seq < #{beforeSeq}
            ORDER BY seq DESC
            LIMIT #{limit}
            """)
    List<ChatMessageEntity> selectByCursor(@Param("userId") Long userId,
                                           @Param("sessionId") Long sessionId,
                                           @Param("beforeSeq") long beforeSeq,
                                           @Param("limit") int limit);

    /**
     * 关键词搜提问。走 idx_msg_content_trgm（gin_trgm_ops + ILIKE）。
     */
    @Select("""
            SELECT message_id, user_id, session_id, seq, role, content, token_count, created_at
            FROM chat_message
            WHERE user_id = #{userId}
              AND role = 'user'
              AND content ILIKE ('%' || #{keyword} || '%')
            ORDER BY seq DESC
            LIMIT #{limit}
            """)
    List<ChatMessageEntity> searchQuestions(@Param("userId") Long userId,
                                           @Param("keyword") String keyword,
                                           @Param("limit") int limit);

    /**
     * 取某轮区间内的对话消息（只含 user / ai，工具行不参与摘要），按 seq 升序。
     * 区间是 {@code (afterTurn, throughTurn]}：afterTurn 是上次摘要覆盖到的轮次。
     */
    @Select("""
            SELECT message_id, user_id, session_id, turn_no, seq, role, content, token_count, created_at
            FROM chat_message
            WHERE user_id = #{userId}
              AND session_id = #{sessionId}
              AND turn_no > #{afterTurn}
              AND turn_no <= #{throughTurn}
              AND role IN ('user', 'ai')
            ORDER BY seq
            """)
    List<ChatMessageEntity> selectTurnRange(@Param("userId") Long userId,
                                            @Param("sessionId") Long sessionId,
                                            @Param("afterTurn") int afterTurn,
                                            @Param("throughTurn") int throughTurn);
}
