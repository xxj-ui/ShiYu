package com.shanyangcode.infintechatagent.model.dto;

import lombok.Data;

@Data
public class ChatRequest {

    private Long sessionId;

    private Long userId;

    private String prompt;

    /**
     * 客户端 IANA 时区（如 Asia/Shanghai），由前端 Intl.DateTimeFormat().resolvedOptions().timeZone 提供。
     * 缺失时后端按 Asia/Shanghai 处理并记日志，不报错（老客户端 / curl 调用）。
     */
    private String timezone;
}