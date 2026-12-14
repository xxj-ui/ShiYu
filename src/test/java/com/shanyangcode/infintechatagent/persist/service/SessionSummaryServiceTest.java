package com.shanyangcode.infintechatagent.persist.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shanyangcode.infintechatagent.config.MemoryProperties;
import com.shanyangcode.infintechatagent.persist.dto.SummaryCandidate;
import com.shanyangcode.infintechatagent.persist.entity.ChatMessageEntity;
import com.shanyangcode.infintechatagent.persist.entity.ChatSessionEntity;
import com.shanyangcode.infintechatagent.persist.mapper.ChatMessageMapper;
import com.shanyangcode.infintechatagent.persist.mapper.ChatSessionMapper;
import dev.langchain4j.model.chat.ChatModel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 会话摘要服务单测（Mapper 与模型都用 Mockito 替身）。
 * 覆盖：抢不到任务就跳过、校验失败保留旧摘要、成功则写回并推进轮次、注入文本带声明。
 */
@ExtendWith(MockitoExtension.class)
class SessionSummaryServiceTest {

    @Mock
    private ChatSessionMapper chatSessionMapper;

    @Mock
    private ChatMessageMapper chatMessageMapper;

    @Mock
    private ChatModel summaryChatModel;

    private SessionSummaryService service;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        service = new SessionSummaryService(chatSessionMapper, chatMessageMapper, summaryChatModel,
                new MemoryProperties(), objectMapper);
    }

    private static SummaryCandidate candidate() {
        SummaryCandidate candidate = new SummaryCandidate();
        candidate.setUserId(1L);
        candidate.setSessionId(2L);
        candidate.setCompletedTurn(3);
        candidate.setSummaryUpdatedTurn(0);
        candidate.setSummaryRevision(0);
        return candidate;
    }

    private static ChatMessageEntity message(int turnNo, String role, String content) {
        ChatMessageEntity entity = new ChatMessageEntity();
        entity.setTurnNo(turnNo);
        entity.setRole(role);
        entity.setContent(content);
        return entity;
    }

    @Test
    @DisplayName("抢不到任务时不调模型")
    void skipsWhenClaimFails() {
        when(chatSessionMapper.claimSummary(1L, 2L)).thenReturn(0);

        assertFalse(service.processOne(candidate()));

        verifyNoInteractions(summaryChatModel);
    }

    @Test
    @DisplayName("没有新增轮次时直接跳过")
    void skipsWhenNoNewTurns() {
        SummaryCandidate empty = candidate();
        empty.setSummaryUpdatedTurn(3);

        assertFalse(service.processOne(empty));

        verify(chatSessionMapper, never()).claimSummary(anyLong(), anyLong());
    }

    @Test
    @DisplayName("校验通过则写回并推进覆盖轮次")
    void writesWhenValid() {
        when(chatSessionMapper.claimSummary(1L, 2L)).thenReturn(1);
        when(chatMessageMapper.selectTurnRange(1L, 2L, 0, 3))
                .thenReturn(List.of(message(1, "user", "mysql 索引"), message(1, "ai", "聚簇索引")));
        when(chatSessionMapper.selectSummaryState(1L, 2L)).thenReturn(null);
        when(summaryChatModel.chat(anyString())).thenReturn(
                "{\"synopsis\":\"聊了索引\",\"keyPoints\":[{\"text\":\"聚簇索引\",\"turnNo\":1}],\"pendingWork\":[]}");

        assertTrue(service.processOne(candidate()));

        verify(chatSessionMapper).finishSummary(eq(1L), eq(2L), anyString(), eq(3));
        verify(chatSessionMapper, never()).failSummary(anyLong(), anyLong(), anyInt());
    }

    @Test
    @DisplayName("校验失败时保留旧摘要并记一次失败")
    void keepsOldSummaryWhenInvalid() {
        when(chatSessionMapper.claimSummary(1L, 2L)).thenReturn(1);
        when(chatMessageMapper.selectTurnRange(1L, 2L, 0, 3))
                .thenReturn(List.of(message(1, "user", "问题")));
        when(chatSessionMapper.selectSummaryState(1L, 2L)).thenReturn(null);
        when(summaryChatModel.chat(anyString())).thenReturn("我总结一下：聊了索引");

        assertFalse(service.processOne(candidate()));

        verify(chatSessionMapper, never()).finishSummary(anyLong(), anyLong(), anyString(), anyInt());
        verify(chatSessionMapper).failSummary(1L, 2L, 3);
    }

    @Test
    @DisplayName("模型调用抛异常也只记失败，不影响其它会话")
    void handlesModelFailure() {
        when(chatSessionMapper.claimSummary(1L, 2L)).thenReturn(1);
        when(chatMessageMapper.selectTurnRange(1L, 2L, 0, 3))
                .thenReturn(List.of(message(1, "user", "问题")));
        when(chatSessionMapper.selectSummaryState(1L, 2L)).thenReturn(null);
        when(summaryChatModel.chat(anyString())).thenThrow(new RuntimeException("timeout"));

        assertFalse(service.processOne(candidate()));

        verify(chatSessionMapper).failSummary(1L, 2L, 3);
    }

    @Test
    @DisplayName("没有摘要时注入文本为空")
    void promptEmptyWithoutSummary() {
        ChatSessionEntity state = new ChatSessionEntity();

        when(chatSessionMapper.selectSummaryState(1L, 2L)).thenReturn(state);

        assertEquals("", service.forPrompt(1L, 2L));
    }

    @Test
    @DisplayName("有摘要时注入文本带固定声明")
    void promptContainsDeclaration() {
        ChatSessionEntity state = new ChatSessionEntity();
        state.setSummary("{\"synopsis\":\"聊了索引\",\"keyPoints\":[{\"text\":\"聚簇索引\",\"turnNo\":2}],\"pendingWork\":[]}");
        state.setSummaryUpdatedTurn(2);

        when(chatSessionMapper.selectSummaryState(1L, 2L)).thenReturn(state);

        String prompt = service.forPrompt(1L, 2L);

        assertTrue(prompt.startsWith(SessionSummaryService.DECLARATION));
        assertTrue(prompt.contains("聚簇索引"));
        assertTrue(prompt.contains("第 2 轮"));
    }
}
