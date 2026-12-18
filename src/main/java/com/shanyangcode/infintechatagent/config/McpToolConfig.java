package com.shanyangcode.infintechatagent.config;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import dev.langchain4j.mcp.McpToolProvider;
import dev.langchain4j.mcp.client.DefaultMcpClient;
import dev.langchain4j.mcp.client.McpClient;
import dev.langchain4j.mcp.client.transport.http.HttpMcpTransport;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@Slf4j
public class McpToolConfig {

    /** 智谱开放平台的 API Key（application.yml 的 bigmodel.api-key） */
    @Value("${bigmodel.api-key}")
    private String bigmodelApiKey;

    /** 客户端联网搜索开关（application.yml 的 mcp.client.enabled，默认 false） */
    @Value("${mcp.client.enabled:false}")
    private boolean clientEnabled;

    /** 智谱 web_search MCP 的 SSE 端点 */
    private static final String ZHIPU_SEARCH_SSE_URL =
            "https://open.bigmodel.cn/api/mcp/web_search/sse?Authorization=";

    /**
     * 该 MCP server 暴露 6 个搜索工具（Baidu/Sogou/Quark/Pro/Std/Global），语义高度重叠，
     * 全暴露会降低模型的选择准确率，这里只放行 2 个：
     * webSearchPro（通用，参数最全）、webSearchGlobal（英文/海外内容）。
     */
    private static final List<String> ALLOWED_SEARCH_TOOLS = List.of(
            "webSearchPro",
            "webSearchGlobal"
    );

    @Bean
    public McpToolProvider mcpToolProvider() {
        if (!clientEnabled) {
            log.info("⏭️ MCP 联网搜索已关闭（mcp.client.enabled=false）");
            return McpToolProvider.builder().mcpClients(List.of()).build();
        }

        List<McpClient> clients = new ArrayList<>();

        // MCP 联网搜索（智谱 web_search，SSE 传输）
        try {
            McpClient searchClient = new DefaultMcpClient.Builder()
                    .key("BigModelSearchMcpClient")
                    .transport(new HttpMcpTransport.Builder()
                            .sseUrl(ZHIPU_SEARCH_SSE_URL + bigmodelApiKey.trim())
                            // 智谱这条 SSE 空闲时不发心跳，而 transport 默认超时是 60 秒
                            // （反编译确认 Duration.ofSeconds(60L) 同时作用于 okhttp 的
                            //  call/connect/read/write），于是每 65 秒就"读超时→重连"一次，
                            // 日志里表现为一直 Trying to reconnect。调到 30 分钟即可；
                            // 单次工具调用仍受 DefaultMcpClient.toolExecutionTimeout(60s) 约束。
                            .timeout(Duration.ofMinutes(30))
                            .build())
                    .build();
            clients.add(searchClient);
            log.info("✅ MCP 联网搜索已创建（智谱 web_search, SSE）");
        } catch (Exception e) {
            log.warn("⚠️ MCP 联网搜索创建失败，不影响核心功能: {}", e.getMessage());
        }

        if (clients.isEmpty()) {
            log.info("⏭️ 未注册任何 MCP 工具");
            return McpToolProvider.builder().mcpClients(List.of()).build();
        }

        return McpToolProvider.builder()
                .mcpClients(clients)
                .filterToolNames(ALLOWED_SEARCH_TOOLS.toArray(new String[0]))
                .build();
    }
}
