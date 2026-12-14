package com.shanyangcode.infintechatagent.controller;

import com.shanyangcode.infintechatagent.persist.entity.ChatMessageEntity;
import com.shanyangcode.infintechatagent.persist.entity.ChatSessionEntity;
import com.shanyangcode.infintechatagent.persist.service.ChatHistoryService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 历史会话查询接口（见 docs/design/会话持久化设计.md 第 7 节）。
 *
 * <p>路径会带上 context-path：实际地址是 {@code /api/history/...}。
 * 三个接口都是只读，userId 必传——查询 SQL 里也带 userId 条件，避免改个 sessionId 就能看别人的记录。
 */
@RestController
@RequestMapping("/history")
@RequiredArgsConstructor
@Slf4j
public class HistoryController {

    private final ChatHistoryService chatHistoryService;

    /**
     * 列出某用户的会话，按最近活跃倒序。
     * <p>GET /api/history/sessions?userId=1&limit=20
     */
    @GetMapping("/sessions")
    public List<ChatSessionEntity> sessions(@RequestParam Long userId,
                                            @RequestParam(required = false) Integer limit) {
        return chatHistoryService.listSessions(userId, limit);
    }

    /**
     * 游标分页查会话历史。
     * <p>GET /api/history/messages?userId=1&sessionId=100&beforeSeq=1732...&limit=20
     * <p>首页不传 beforeSeq；下一页把上一页最后一条的 seq 作为 beforeSeq 传回来。
     */
    @GetMapping("/messages")
    public List<ChatMessageEntity> messages(@RequestParam Long userId,
                                            @RequestParam Long sessionId,
                                            @RequestParam(required = false) Long beforeSeq,
                                            @RequestParam(required = false) Integer limit) {
        return chatHistoryService.listMessages(userId, sessionId, beforeSeq, limit);
    }

    /**
     * 关键词搜提问（只搜 role=user）。
     * <p>GET /api/history/search?userId=1&q=分布式锁
     */
    @GetMapping("/search")
    public List<ChatMessageEntity> search(@RequestParam Long userId,
                                          @RequestParam String q,
                                          @RequestParam(required = false) Integer limit) {
        return chatHistoryService.searchQuestions(userId, q, limit);
    }
}
