package com.shanyangcode.infintechatagent.persist.entity;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 时间字段类型守卫：DDL 里是 timestamptz 的列，实体必须用 {@link OffsetDateTime}。
 *
 * <p>为什么需要这个测试：pgjdbc 42.7 起拒绝把 TIMESTAMPTZ 读成 {@code LocalDateTime}
 * （{@code Cannot convert the column of type TIMESTAMPTZ to requested type java.time.LocalDateTime}），
 * 而 MyBatis 的 {@code LocalDateTimeTypeHandler} 内部正是 {@code getObject(col, LocalDateTime.class)}。
 * 一旦有人把字段改回去，只有真库查询才会炸，单测和编译都发现不了 —— 这个测试就是补这个洞。
 *
 * <p>只做纯反射，不起 Spring、不连库，属于常规单测（CI 里一定会跑）。
 */
class TimestamptzFieldTypeTest {

    /** 对 DDL 中 `timestamptz` 的列，字段名 → 期望类型 */
    @Test
    @DisplayName("chat_session 的两个时间列是 OffsetDateTime")
    void sessionTimestampsAreOffsetDateTime() throws Exception {
        assertFieldType(ChatSessionEntity.class, "firstSeenAt", OffsetDateTime.class);
        assertFieldType(ChatSessionEntity.class, "lastActiveAt", OffsetDateTime.class);
    }

    @Test
    @DisplayName("chat_message.created_at 是 OffsetDateTime")
    void messageCreatedAtIsOffsetDateTime() throws Exception {
        assertFieldType(ChatMessageEntity.class, "createdAt", OffsetDateTime.class);
    }

    @Test
    @DisplayName("persist 实体里不允许出现 LocalDateTime 字段（timestamptz 会读不出来）")
    void noLocalDateTimeFields() {
        List<String> offenders = new ArrayList<>();
        for (Class<?> type : List.of(ChatSessionEntity.class, ChatMessageEntity.class)) {
            for (Field field : type.getDeclaredFields()) {
                if (field.getType() == LocalDateTime.class) {
                    offenders.add(type.getSimpleName() + "." + field.getName());
                }
            }
        }
        assertTrue(offenders.isEmpty(),
                "以下字段是 LocalDateTime，读 timestamptz 列会抛异常，请改成 OffsetDateTime: " + offenders);
    }

    private static void assertFieldType(Class<?> type, String name, Class<?> expected) throws Exception {
        Field field = type.getDeclaredField(name);
        assertNotNull(field, type.getSimpleName() + " 缺少字段 " + name);
        assertEquals(expected, field.getType(),
                type.getSimpleName() + "." + name + " 应为 " + expected.getSimpleName()
                        + "，实际是 " + field.getType().getSimpleName());
    }
}
