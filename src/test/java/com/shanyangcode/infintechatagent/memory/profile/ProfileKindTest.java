package com.shanyangcode.infintechatagent.memory.profile;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * kind 归一单测：别名映射、白名单、大小写与空值。
 * 对应 openspec "kind 归并与覆盖"。
 */
class ProfileKindTest {

    private static final List<String> WHITELIST = List.of("职业", "技术栈", "岗位目标", "偏好", "约束");
    private static final Map<String, String> ALIASES = Map.of(
            "工作", "职业",
            "技能", "技术栈",
            "目标岗位", "岗位目标");

    @Test
    @DisplayName("白名单内的规范名直接通过")
    void acceptsWhitelisted() {
        ProfileKind.Normalized result = ProfileKind.normalize("职业", WHITELIST, ALIASES);

        assertTrue(result.ok());
        assertEquals("职业", result.kind());
    }

    @Test
    @DisplayName("别名归并到规范名")
    void mergesAlias() {
        assertEquals("职业", ProfileKind.normalize("工作", WHITELIST, ALIASES).kind());
        assertEquals("技术栈", ProfileKind.normalize("技能", WHITELIST, ALIASES).kind());
        assertEquals("岗位目标", ProfileKind.normalize("目标岗位", WHITELIST, ALIASES).kind());
    }

    @Test
    @DisplayName("去空格并按小写比较（英文类别也能写）")
    void trimsAndIgnoresCase() {
        List<String> english = List.of("Job", "stack");
        Map<String, String> aliases = Map.of("job", "Job");

        assertEquals("Job", ProfileKind.normalize("  JOB ", english, aliases).kind());
        assertEquals("stack", ProfileKind.normalize(" Stack ", english, aliases).kind());
    }

    @Test
    @DisplayName("白名单外的 kind 被拒绝并说明允许值")
    void rejectsUnknown() {
        ProfileKind.Normalized result = ProfileKind.normalize("星座", WHITELIST, ALIASES);

        assertFalse(result.ok());
        assertTrue(result.reason().contains("白名单"));
    }

    @Test
    @DisplayName("空 kind 被拒绝")
    void rejectsBlank() {
        assertFalse(ProfileKind.normalize(null, WHITELIST, ALIASES).ok());
        assertFalse(ProfileKind.normalize("   ", WHITELIST, ALIASES).ok());
    }
}
