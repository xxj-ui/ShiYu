package com.shanyangcode.infintechatagent.ai;

import com.shanyangcode.infintechatagent.config.ChatMemoryConfig;
import com.shanyangcode.infintechatagent.memory.TurnBuffer;
import com.shanyangcode.infintechatagent.memory.prompt.SystemPromptAssembler;
import com.shanyangcode.infintechatagent.memory.TurnContext;
import com.shanyangcode.infintechatagent.memory.TurnContextHolder;
import com.shanyangcode.infintechatagent.Monitor.InstrumentedToolProvider;
import com.shanyangcode.infintechatagent.Monitor.ToolMetricsCollector;
import com.shanyangcode.infintechatagent.memory.WindowChatMemory;
import com.shanyangcode.infintechatagent.memory.window.StoredMessage;
import com.shanyangcode.infintechatagent.memory.window.WindowParams;
import com.shanyangcode.infintechatagent.memory.window.WindowSnapshotCache;
import com.shanyangcode.infintechatagent.persist.entity.ChatMessageEntity;
import com.shanyangcode.infintechatagent.persist.mapper.ChatMessageMapper;
import com.shanyangcode.infintechatagent.persist.service.ChatTurnService;
import com.shanyangcode.infintechatagent.tool.BusinessTool;
import com.shanyangcode.infintechatagent.tool.EmailTool;
import com.shanyangcode.infintechatagent.tool.ProfileTool;
import com.shanyangcode.infintechatagent.tool.RagTool;
import dev.langchain4j.mcp.McpToolProvider;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.service.AiServices;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.ArrayList;
import java.util.List;

/**
 * AiServices 装配。
 *
 * <p>记忆实现是 {@link WindowChatMemory}：窗口来自 PostgreSQL（Redis 只做快照），
 * 本轮消息先进内存缓冲，轮末由 {@link ChatTurnService#finish} 统一落库。
 *
 * <p>{@code TimeTool} 已移除：当前时间由每轮注入的环境说明提供，保留工具会让模型在同一信息上
 * 有两条获取路径。
 */
@Configuration
@Slf4j
public class AiChatService {

    /** 一次提问最多连续调用几次工具，防止模型反复调用把成本放大 */
    private static final int MAX_TOOL_INVOCATIONS = 8;

    /** 单次组装最多从数据库读多少条消息：40 轮 × 2 + 工具行余量 */
    private static final int HISTORY_LOAD_LIMIT = 400;

    @Resource
    private ChatModel chatModel;

    @Resource
    private McpToolProvider mcpToolProvider;

    @Resource
    private ChatMemoryConfig chatMemoryConfig;

    @Resource
    private WindowSnapshotCache snapshotCache;

    @Resource
    private ChatMessageMapper chatMessageMapper;

    @Resource
    private ChatTurnService chatTurnService;

    @Resource
    private RagTool ragTool;

    @Resource
    private EmailTool emailTool;

    @Resource
    private ProfileTool profileTool;

    @Resource
    private BusinessTool businessTool;

    @Resource
    private ToolMetricsCollector toolMetricsCollector;

    @Resource
    private SystemPromptAssembler systemPromptAssembler;

    @Resource
    private StreamingChatModel streamingChatModel;

    @Bean
    public AiChat aiChat() {

        WindowParams windowParams = chatTurnService.windowParams();

        return AiServices.builder(AiChat.class)
                .chatModel(chatModel)
                .streamingChatModel(streamingChatModel)

                // 不配置 contentRetriever：检索由模型自主调用 RagTool.retrieve，
                // 无条件自动检索会与工具调用重复检索同一句话。

                // 系统提示词 = 固定 base + 用户档案段 + 本会话提要段；入参 memoryId 为 "userId:sessionId"
                .systemMessageProvider(systemPromptAssembler::assemble)
                .chatMemoryProvider(memoryId -> new WindowChatMemory(
                        String.valueOf(memoryId), TurnContextHolder::get, snapshotCache, windowParams,
                        this::loadHistory, chatTurnService::persistUser))
                // 本地工具走「规格 → 执行器」注册表：流式入口里工具跑在模型客户端线程上，
                // 需要按 memoryId 把轮上下文借回当前线程（否则 ProfileTool 报"缺少会话上下文"）
                .tools(TurnBoundTools.of(toolMetricsCollector, ragTool, emailTool, profileTool, businessTool))
                .toolProvider(new InstrumentedToolProvider(mcpToolProvider, toolMetricsCollector))
                .maxSequentialToolsInvocations(MAX_TOOL_INVOCATIONS)
                .build();
    }

    /** 从数据库取最近若干条消息，转成窗口组装需要的形态（升序） */
    private List<StoredMessage> loadHistory(TurnContext ctx) {
        List<ChatMessageEntity> rows = chatMessageMapper.selectRecent(
                ctx.getUserId(), ctx.getSessionId(), HISTORY_LOAD_LIMIT);
        List<StoredMessage> messages = new ArrayList<>(rows.size());
        // Mapper 返回 seq 倒序，这里反转成升序喂给窗口组装
        for (int i = rows.size() - 1; i >= 0; i--) {
            ChatMessageEntity row = rows.get(i);
            String role = row.getRole() == null ? "" : row.getRole().toLowerCase();
            // 老数据：带工具调用的 ai 行只有占位文本、没有结构化请求，同样跳过
            boolean legacyPlaceholder = "ai".equals(role)
                    && TurnBuffer.TOOL_CALL_PLACEHOLDER.equals(row.getContent());
            messages.add(new StoredMessage(
                    row.getSeq() == null ? 0L : row.getSeq(),
                    role,
                    row.getContent() == null ? "" : row.getContent(),
                    legacyPlaceholder));
        }
        return messages;
    }

}
