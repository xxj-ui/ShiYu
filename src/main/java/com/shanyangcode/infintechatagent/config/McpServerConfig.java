package com.shanyangcode.infintechatagent.config;

import com.shanyangcode.infintechatagent.tool.RagTool;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * MCP Server 侧装配。
 *
 * <p>同包的 {@link McpToolConfig} 是<b>客户端</b>：连智谱 web_search 把别人的工具拉进来用。
 * 本类是<b>服务端</b>：把本项目的方法暴露出去给别人调。两者互不影响，可同时存在。
 *
 * <p>只扫 Spring AI 的 {@code @Tool} 注解。{@link RagTool} 的 {@code retrieve} 同时带
 * LangChain4j 与 Spring AI 两个注解，因此既供本项目模型调用，也对外暴露为 MCP 工具。
 * 知识写入类工具（{@code addKnowledgeToRag}）已随客服改造删除，知识库不再有模型写入路径。
 */
@Configuration
public class McpServerConfig {

    @Bean
    public ToolCallbackProvider ragToolCallbackProvider(RagTool ragTool) {
        return MethodToolCallbackProvider.builder()
                .toolObjects(ragTool)
                .build();
    }
}
