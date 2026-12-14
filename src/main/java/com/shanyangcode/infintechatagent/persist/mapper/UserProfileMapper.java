package com.shanyangcode.infintechatagent.persist.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.shanyangcode.infintechatagent.persist.entity.UserProfileEntity;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.UUID;

/**
 * 档案卡 Mapper。表只有几十行量级，按 {@code uk_user_profile_kind(user_id, kind)} 定位。
 */
public interface UserProfileMapper extends BaseMapper<UserProfileEntity> {

    /** 该用户的全部条目，按更新时间倒序（注入时超预算就从末尾丢） */
    @Select("""
            SELECT id, user_id, kind, content, revision, source_message_id, created_at, updated_at
            FROM user_profile
            WHERE user_id = #{userId}
            ORDER BY updated_at DESC, id DESC
            """)
    List<UserProfileEntity> selectByUser(@Param("userId") Long userId);

    @Select("""
            SELECT id, user_id, kind, content, revision, source_message_id, created_at, updated_at
            FROM user_profile
            WHERE user_id = #{userId} AND kind = #{kind}
            """)
    UserProfileEntity selectByKind(@Param("userId") Long userId, @Param("kind") String kind);

    /**
     * 覆盖写：同 kind 存在时更新内容、revision+1、刷新 updated_at，并记录来源消息。
     * 一条语句完成"读-比-写"，避免并发下丢更新。
     */
    @Insert("""
            INSERT INTO user_profile (user_id, kind, content, revision, source_message_id)
            VALUES (#{userId}, #{kind}, #{content}, 1, CAST(#{sourceMessageId} AS uuid))
            ON CONFLICT (user_id, kind)
            DO UPDATE SET content = EXCLUDED.content,
                          revision = user_profile.revision + 1,
                          source_message_id = EXCLUDED.source_message_id,
                          updated_at = now()
            """)
    int upsert(@Param("userId") Long userId,
               @Param("kind") String kind,
               @Param("content") String content,
               @Param("sourceMessageId") UUID sourceMessageId);

    @Delete("DELETE FROM user_profile WHERE user_id = #{userId} AND kind = #{kind}")
    int deleteByKind(@Param("userId") Long userId, @Param("kind") String kind);
}
