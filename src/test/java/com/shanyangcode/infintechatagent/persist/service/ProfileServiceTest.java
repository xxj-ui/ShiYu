package com.shanyangcode.infintechatagent.persist.service;

import com.shanyangcode.infintechatagent.config.MemoryProperties;
import com.shanyangcode.infintechatagent.persist.entity.UserProfileEntity;
import com.shanyangcode.infintechatagent.persist.mapper.UserProfileMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 档案读写服务单测（Mapper 用 Mockito 替身）。
 */
@ExtendWith(MockitoExtension.class)
class ProfileServiceTest {

    @Mock
    private UserProfileMapper userProfileMapper;

    private ProfileService profileService;

    @BeforeEach
    void setUp() {
        profileService = new ProfileService(userProfileMapper, new MemoryProperties());
    }

    private static UserProfileEntity entity(String kind, String content, int revision) {
        UserProfileEntity item = new UserProfileEntity();
        item.setKind(kind);
        item.setContent(content);
        item.setRevision(revision);
        return item;
    }

    @Test
    @DisplayName("保存时归并 kind 并上报 revision")
    void savesWithMergedKind() {
        UUID source = UUID.randomUUID();
        when(userProfileMapper.selectByKind(1L, "称呼")).thenReturn(entity("称呼", "王女士", 2));

        ProfileService.WriteResult result = profileService.save(1L, "怎么称呼", "王女士", source);

        assertTrue(result.ok());
        assertTrue(result.message().contains("称呼"));
        assertTrue(result.message().contains("第 2 版"));
        verify(userProfileMapper).upsert(1L, "称呼", "王女士", source);
    }

    @Test
    @DisplayName("命中敏感信息时不写库")
    void rejectsSensitiveContent() {
        ProfileService.WriteResult result = profileService.save(1L, "称呼", "手机号 13812345678", null);

        assertFalse(result.ok());
        assertTrue(result.message().contains("手机号"));
        verify(userProfileMapper, never()).upsert(any(), any(), any(), any());
    }

    @Test
    @DisplayName("kind 不在白名单时不写库")
    void rejectsUnknownKind() {
        assertFalse(profileService.save(1L, "星座", "处女座", null).ok());
        verify(userProfileMapper, never()).upsert(any(), any(), any(), any());
    }

    @Test
    @DisplayName("删除走归并后的 kind")
    void deletesMergedKind() {
        when(userProfileMapper.deleteByKind(1L, "称呼")).thenReturn(1);

        ProfileService.WriteResult result = profileService.delete(1L, "怎么称呼");

        assertTrue(result.ok());
        assertTrue(result.message().contains("已删除"));
    }

    @Test
    @DisplayName("没有档案时注入文本为空串")
    void promptEmptyWhenNoRows() {
        when(userProfileMapper.selectByUser(1L)).thenReturn(List.of());

        assertEquals("", profileService.forPrompt(1L));
    }

    @Test
    @DisplayName("有档案时渲染成档案段")
    void promptRendersRows() {
        when(userProfileMapper.selectByUser(1L)).thenReturn(List.of(
                entity("称呼", "王女士", 1),
                entity("答复风格", "先看结论", 1)));

        String prompt = profileService.forPrompt(1L);

        assertTrue(prompt.startsWith("[用户档案]"));
        assertTrue(prompt.contains("- 称呼：王女士"));
        assertTrue(prompt.contains("- 答复风格：先看结论"));
    }

    @Test
    @DisplayName("userId 为空时不做任何查询")
    void skipsNullUser() {
        assertFalse(profileService.save(null, "称呼", "x", null).ok());
        assertEquals("", profileService.forPrompt(null));
        verify(userProfileMapper, never()).selectByUser(eq(null));
    }
}
