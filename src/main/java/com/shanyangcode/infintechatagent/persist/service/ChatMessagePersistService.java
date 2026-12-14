package com.shanyangcode.infintechatagent.persist.service;

import com.shanyangcode.infintechatagent.persist.dto.ChatMessageEvent;
import com.shanyangcode.infintechatagent.persist.mapper.ChatMessageMapper;
import com.shanyangcode.infintechatagent.persist.mapper.ChatSessionMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 落库执行器：只做"事件 → 两张表"，不关心消息从哪来。
 *
 * <p>放在 Service 层而不是让 {@code CompressibleChatMemory} 直接调 Mapper，
 * 有两个原因：
 * <ul>
 *   <li>LangChain4j 消息到 {@code ChatMessageEvent} 的转换留在记忆层，本类不依赖 LangChain4j；</li>
 *   <li>记忆层构造参数只增加一个依赖，而不是两个 Mapper（它本来就有 11 个参数了）。</li>
 * </ul>
 *
 * <p>异常一律吞掉并记日志：落库失败不能影响对话（文档第 8 节故障矩阵）。
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ChatMessagePersistService {

    private final ChatMessageMapper chatMessageMapper;
    private final ChatSessionMapper chatSessionMapper;

    /**
     * 写入一条消息，并维护会话汇总。
     *
     * @param event 已算好 seq 的落库载荷；null 直接忽略（SystemMessage 等不入库的类型）
     */
    public void persist(ChatMessageEvent event) {
        if (event == null) {
            return;
        }
        try {
            int inserted = chatMessageMapper.insertIgnore(event);
            // 只有真的插入了新行才累加会话计数，重复投递不会重复计数
            if (inserted > 0) {
                chatSessionMapper.upsertCount(event.userId(), event.sessionId());
            }
        } catch (Exception e) {
            log.error("[会话落库] 失败，session={}, role={}, seq={}（不影响对话）: {}",
                    event.sessionId(), event.role(), event.seq(), e.getMessage(), e);
        }
    }

    /**
     * 轮末统一写入：一个事务写本轮全部 ai / tool 行，并按实际插入条数累加会话计数。
     *
     * <p>异常抛给调用方（{@code ChatTurnService.finish} 在 {@code @Transactional} 里），
     * 由它决定是否回滚 —— 轮末这批要么全进要么全不进，不能留半截。
     */
    @Transactional
    public void persistAll(List<ChatMessageEvent> events) {
        if (events == null || events.isEmpty()) {
            return;
        }
        int inserted = 0;
        for (ChatMessageEvent event : events) {
            inserted += chatMessageMapper.insertIgnore(event);
        }
        if (inserted > 0) {
            ChatMessageEvent first = events.get(0);
            for (int i = 0; i < inserted; i++) {
                chatSessionMapper.upsertCount(first.userId(), first.sessionId());
            }
        }
    }
}
