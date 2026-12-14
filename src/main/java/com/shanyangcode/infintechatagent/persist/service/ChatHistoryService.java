package com.shanyangcode.infintechatagent.persist.service;

import com.shanyangcode.infintechatagent.persist.entity.ChatMessageEntity;
import com.shanyangcode.infintechatagent.persist.entity.ChatSessionEntity;
import com.shanyangcode.infintechatagent.persist.mapper.ChatMessageMapper;
import com.shanyangcode.infintechatagent.persist.mapper.ChatSessionMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 历史会话查询。三个接口对应文档第 7 节，全部是只读。
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ChatHistoryService {

    /** 单次最多返回条数，防止前端传个巨大数把内存打满 */
    private static final int MAX_LIMIT = 100;
    private static final int DEFAULT_LIMIT = 20;

    private final ChatMessageMapper chatMessageMapper;
    private final ChatSessionMapper chatSessionMapper;

    /** 列出某用户的会话（按最近活跃倒序） */
    public List<ChatSessionEntity> listSessions(Long userId, Integer limit) {
        if (userId == null) {
            return List.of();
        }
        return chatSessionMapper.selectByUser(userId, normalize(limit));
    }

    /**
     * 游标分页查会话历史。
     *
     * @param beforeSeq 上一页最后一条的 seq；首页传 null 表示从最新开始
     */
    public List<ChatMessageEntity> listMessages(Long userId, Long sessionId, Long beforeSeq, Integer limit) {
        if (userId == null || sessionId == null) {
            return List.of();
        }
        long cursor = (beforeSeq == null || beforeSeq <= 0) ? Long.MAX_VALUE : beforeSeq;
        return chatMessageMapper.selectByCursor(userId, sessionId, cursor, normalize(limit));
    }

    /** 关键词搜提问（只搜 role=user 的消息） */
    public List<ChatMessageEntity> searchQuestions(Long userId, String keyword, Integer limit) {
        if (userId == null || keyword == null || keyword.isBlank()) {
            return List.of();
        }
        return chatMessageMapper.searchQuestions(userId, keyword.trim(), normalize(limit));
    }

    private int normalize(Integer limit) {
        if (limit == null || limit <= 0) {
            return DEFAULT_LIMIT;
        }
        return Math.min(limit, MAX_LIMIT);
    }
}
