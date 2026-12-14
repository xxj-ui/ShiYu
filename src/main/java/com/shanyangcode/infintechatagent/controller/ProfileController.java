package com.shanyangcode.infintechatagent.controller;

import com.shanyangcode.infintechatagent.persist.entity.UserProfileEntity;
import com.shanyangcode.infintechatagent.persist.service.ProfileService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 档案卡只读接口。
 *
 * <p>刻意不提供写入/删除的 HTTP 入口：写入只允许模型通过工具完成，
 * 这样可以保证每条内容都有 {@code source_message_id} 可回溯。
 */
@RestController
@RequestMapping("/profile")
@RequiredArgsConstructor
public class ProfileController {

    private final ProfileService profileService;

    @GetMapping
    public Map<String, Object> list(@RequestParam("userId") Long userId) {
        List<UserProfileEntity> items = profileService.list(userId);

        List<Map<String, Object>> payload = items.stream().map(item -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("kind", item.getKind());
            row.put("content", item.getContent());
            row.put("revision", item.getRevision());
            row.put("updatedAt", item.getUpdatedAt() == null ? null : item.getUpdatedAt().toString());
            return row;
        }).toList();

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("items", payload);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", "ok");
        body.put("data", data);
        return body;
    }
}
