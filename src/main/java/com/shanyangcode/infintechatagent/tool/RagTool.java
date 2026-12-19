package com.shanyangcode.infintechatagent.tool;

import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.ContentMetadata;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.rag.query.Query;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.stream.Collectors;

@Component
@Slf4j
public class RagTool {

    /**
     * 完整检索链路：混合检索（语义路 maxResults=20 / minScore=0.70 + 关键词路 top20 → RRF k=60 取 3）。
     * 由 RagConfig#contentRetriever 装配，运行时实例是 HybridContentRetriever。
     * 本类只负责调用它并把结果转成文本，不再自己 embed / search。
     */
    @Resource
    private ContentRetriever contentRetriever;


    /**
     * 知识检索。两用：
     * <ul>
     *   <li>本地模型自主调用（LangChain4j 注解，AiServices 反射注册成 function calling 工具）；</li>
     *   <li>对外 MCP 工具（Spring AI 注解，McpServerConfig 注册成 MCP tool）。</li>
     * </ul>
     * 两个 {@code @Tool} 同名不同包，各扫各的，可以共存于同一方法。
     *
     * <p>检索流程本身不在这里：只转发给 rag 包的 ContentRetriever，
     * 由它串起粗排、精排和降级。
     *
     * @param query 检索语句
     * @return 拼接后的检索结果；检索不到或异常时返回空串（沿用原有契约，不抛异常）
     */
    @dev.langchain4j.agent.tool.Tool("当用户询问产品功能、规格、价格、配送、退换货政策、运费、发票、保修等本知识库可能覆盖的内容时调用，传入完整的自然语言问题。")
    @Tool(name = "retrieve", description = """
            在本地知识库中做语义检索，返回最相关的若干文本片段，每段带来源文件名与相似度。
            适用：用户询问产品功能、规格、价格、配送、退换货政策、发票、保修等已有文档，而对话上下文里找不到答案时。
            不适用：实时信息（用联网搜索工具）、纯闲聊、需要计算的问题。
            输入请用完整的自然语言问句，不要只丢关键词。
            """)
    public String retrieve(
            @ToolParam(description = "检索语句，自然语言描述要查什么，例如「Redis 分布式锁怎么续期」")
            String query) {

        if (query == null || query.isBlank()) {
            log.warn("[RagTool] 检索关键词为空，返回空结果");
            return "";
        }

        try {
            List<Content> contents = contentRetriever.retrieve(Query.from(query));

            if (contents == null || contents.isEmpty()) {
                log.info("[RagTool] 未检索到相关知识，query: {}", query);
                return "";
            }

            String result = contents.stream()
                    .map(this::formatContent)
                    .filter(s -> !s.isEmpty())
                    .collect(Collectors.joining("\n\n---\n\n"));

            log.info("[RagTool] 检索成功，命中 {} 条，query: {}", contents.size(), query);
            return result;

        } catch (Exception e) {
            log.error("[RagTool] 知识检索失败，query: {}", query, e);
            return "";
        }
    }

    /**
     * 把一条 Content 转成给模型看的文本：来源文件名 + 相似度 + 正文。
     * Content 本身不带 score，分数在它的 metadata 里（ContentMetadata.SCORE）；
     * 该值是粗排阶段的向量相似度，重排之后依然保留，不取就丢了来源区分度。
     */
    private String formatContent(Content content) {
        if (content == null || content.textSegment() == null) {
            return "";
        }

        TextSegment segment = content.textSegment();

        String fileName = "未知文件";
        if (segment.metadata() != null) {
            String fromMeta = segment.metadata().getString("file_name");
            if (fromMeta != null && !fromMeta.isBlank()) {
                fileName = fromMeta;
            }
        }

        Double score = null;
        if (content.metadata() != null) {
            Object rawScore = content.metadata().get(ContentMetadata.SCORE);
            if (rawScore instanceof Number number) {
                score = number.doubleValue();
            }
        }

        String text = segment.text() != null ? segment.text() : "";
        return score != null
                ? String.format("【来源：%s | 相似度：%.2f】\n%s", fileName, score, text)
                : String.format("【来源：%s | 命中来源：关键词】\n%s", fileName, text);
    }
}
