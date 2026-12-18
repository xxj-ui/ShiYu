package com.shanyangcode.infintechatagent.ai;

import com.shanyangcode.infintechatagent.config.ChatMemoryConfig;
import com.shanyangcode.infintechatagent.intent.IntentSkillToolProvider;
import com.shanyangcode.infintechatagent.intent.SkillCatalog;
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
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.langchain4j.service.tool.ToolProvider;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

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

    /** sendEmail 工具开关（application.yml 的 features.email-tool.enabled，默认关闭） */
    @Value("${features.email-tool.enabled:false}")
    private boolean emailToolEnabled;

    @Resource
    private SystemPromptAssembler systemPromptAssembler;

    @Resource
    private SkillCatalog skillCatalog;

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
                // 本地工具与 MCP 都走「本轮工具集」：IntentSkillToolProvider 按 TurnContext.activeSkills
                // 给「通用 + 本轮激活 skill 的工具」；识别失败 / unknown / 关闭识别时给全量（现状）。
                // 它内部复用 TurnBoundTools 的注册表（按 memoryId 借还轮上下文）与 MCP 的指标包装。
                .toolProvider(toolProvider())
                .maxSequentialToolsInvocations(MAX_TOOL_INVOCATIONS)
                .build();
    }

    /** 本轮工具集提供者：本地工具（可裁剪）+ MCP 工具（原样） */
    private ToolProvider toolProvider() {
        // sendEmail 默认不注册（开关关闭）；打开 features.email-tool.enabled 才暴露给模型
        Map<ToolSpecification, ToolExecutor> localTools = emailToolEnabled
                ? TurnBoundTools.of(toolMetricsCollector, ragTool, emailTool, profileTool, businessTool)
                : TurnBoundTools.of(toolMetricsCollector, ragTool, profileTool, businessTool);
        ToolProvider mcp = new InstrumentedToolProvider(mcpToolProvider, toolMetricsCollector);
        return new IntentSkillToolProvider(localTools, mcp, skillCatalog);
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
