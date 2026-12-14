package com.shanyangcode.infintechatagent.persist.service;

import com.shanyangcode.infintechatagent.config.MemoryProperties;
import com.shanyangcode.infintechatagent.memory.profile.ProfileGuard;
import com.shanyangcode.infintechatagent.memory.profile.ProfileKind;
import com.shanyangcode.infintechatagent.memory.profile.ProfilePrompt;
import com.shanyangcode.infintechatagent.persist.entity.UserProfileEntity;
import com.shanyangcode.infintechatagent.persist.mapper.UserProfileMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 用户档案卡读写。写入只走工具，这里不做任何"自动推断"。
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ProfileService {

    private final UserProfileMapper userProfileMapper;
    private final MemoryProperties memoryProperties;

    /** 工具返回给模型的一句话结果 */
    public record WriteResult(boolean ok, String message) {
    }

    public WriteResult save(Long userId, String rawKind, String content, UUID sourceMessageId) {
        if (userId == null) {
            return new WriteResult(false, "缺少用户标识，无法保存");
        }
        MemoryProperties.Profile config = memoryProperties.getProfile();

        ProfileKind.Normalized kind = ProfileKind.normalize(rawKind, config.getKindWhitelist(), config.aliasMap());
        if (!kind.ok()) {
            return new WriteResult(false, kind.reason());
        }

        String normalizedContent = content == null ? null : content.trim();
        String violation = ProfileGuard.violation(normalizedContent, config.getMaxContentChars());
        if (violation != null) {
            return new WriteResult(false, violation);
        }

        userProfileMapper.upsert(userId, kind.kind(), normalizedContent, sourceMessageId);
        UserProfileEntity saved = userProfileMapper.selectByKind(userId, kind.kind());
        int revision = saved == null || saved.getRevision() == null ? 1 : saved.getRevision();
        log.info("档案卡写入 user={} kind={} revision={}", userId, kind.kind(), revision);
        return new WriteResult(true, "已保存：" + kind.kind() + " = " + normalizedContent + "（第 " + revision + " 版）");
    }

    public WriteResult delete(Long userId, String rawKind) {
        if (userId == null) {
            return new WriteResult(false, "缺少用户标识");
        }
        MemoryProperties.Profile config = memoryProperties.getProfile();
        ProfileKind.Normalized kind = ProfileKind.normalize(rawKind, config.getKindWhitelist(), config.aliasMap());
        if (!kind.ok()) {
            return new WriteResult(false, kind.reason());
        }
        int deleted = userProfileMapper.deleteByKind(userId, kind.kind());
        return deleted > 0
                ? new WriteResult(true, "已删除：" + kind.kind())
                : new WriteResult(true, "没有找到：" + kind.kind());
    }

    public List<UserProfileEntity> list(Long userId) {
        if (userId == null) {
            return List.of();
        }
        return userProfileMapper.selectByUser(userId);
    }

    /**
     * 注入系统提示词的档案段。无条目时返回空串（不出现空标题）。
     */
    public String forPrompt(Long userId) {
        List<UserProfileEntity> rows = list(userId);
        if (rows.isEmpty()) {
            return "";
        }
        List<ProfilePrompt.Entry> entries = new ArrayList<>(rows.size());
        for (UserProfileEntity row : rows) {
            entries.add(new ProfilePrompt.Entry(row.getKind(), row.getContent()));
        }
        MemoryProperties.Profile config = memoryProperties.getProfile();
        ProfilePrompt.Rendered rendered = ProfilePrompt.render(entries, config.getMaxItems(), config.getMaxChars());
        if (rendered.omitted() > 0) {
            log.debug("档案卡超预算，省略 {} 条 user={}", rendered.omitted(), userId);
        }
        return rendered.text();
    }
}
