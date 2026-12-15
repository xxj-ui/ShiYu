package com.shanyangcode.infintechatagent.config;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.embedding.onnx.bgesmallzhv15.BgeSmallZhV15EmbeddingModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.model.openai.OpenAiChatRequestParameters;
import dev.langchain4j.model.openai.OpenAiStreamingChatModel;
import com.shanyangcode.infintechatagent.Monitor.AiModelMonitorListener;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

import java.time.Duration;
import java.util.List;

@Configuration
@Slf4j
public class DashScopeModelConfig {

    @Value("${ai.model.provider:deepseek}")
    private String provider;

    @Value("${ai.model.api-key}")
    private String apiKey;

    @Value("${ai.model.model-name}")
    private String modelName;

    @Value("${ai.model.base-url}")
    private String baseUrl;

    /** 模型调用监听器：挂上之后 ai_model_* 指标与 llm.call span 才有数据 */
    private final ObjectProvider<AiModelMonitorListener> listenerProvider;

    public DashScopeModelConfig(ObjectProvider<AiModelMonitorListener> listenerProvider) {
        this.listenerProvider = listenerProvider;
    }

    private List<dev.langchain4j.model.chat.listener.ChatModelListener> listeners() {
        AiModelMonitorListener listener = listenerProvider.getIfAvailable();
        return listener == null ? List.of() : List.of(listener);
    }

    @Bean
    @Primary
    public ChatModel chatModel() {
        log.info("✅ AI对话模型: provider={}, model={}", provider, modelName);
        return OpenAiChatModel.builder()
                .apiKey(apiKey)
                .modelName(modelName)
                .baseUrl(baseUrl)
                .timeout(Duration.ofSeconds(60))
                .maxRetries(1)
                .listeners(listeners())
                .build();
    }

    @Bean
    @Primary
    public StreamingChatModel streamingChatModel() {
        log.info("✅ AI流式对话模型: provider={}, model={}", provider, modelName);
        return OpenAiStreamingChatModel.builder()
                .apiKey(apiKey)
                .modelName(modelName)
                .baseUrl(baseUrl)
                .timeout(Duration.ofSeconds(60))
                // 这条模型的默认「思考模式」在流式下会把 reasoning_content 当作必须回传的字段，
                // LangChain4j 不保存它，于是带工具的循环第二轮被服务端 400 拒绝
                // （The `reasoning_content` in the thinking mode must be passed back to the API）。
                // 对话场景不需要思考链，用 reasoning_effort=none 关掉，工具循环即可正常。
                .defaultRequestParameters(OpenAiChatRequestParameters.builder()
                        .reasoningEffort("none")
                        .build())
                .listeners(listeners())
                .build();
    }

    /**
     * 意图识别专用模型：温度 0 求稳定，输出上限小（三路各一个 JSON），不重试
     * （重试会把 2.5s 的 deadline 吃光）；HTTP 超时对齐 intent.recognition.timeout-ms。
     *
     * <p>reasoning_effort=none 必须带上：deepseek-flash 默认思考模式，思考 token 会吃光 max_tokens，
     * 实测 128 上限时响应被截断（finish=length、无正文），澄清路直接判非法降级；关掉后 0.45s、30 token 完成。
     */
    @Bean("intentRecognitionChatModel")
    public ChatModel intentRecognitionChatModel(
            @Value("${intent.recognition.max-tokens:256}") int maxTokens,
            @Value("${intent.recognition.timeout-ms:2500}") long timeoutMs) {
        log.info("✅ 意图识别模型: provider={}, model={}, maxTokens={}, timeoutMs={}",
                provider, modelName, maxTokens, timeoutMs);
        return OpenAiChatModel.builder()
                .apiKey(apiKey)
                .modelName(modelName)
                .baseUrl(baseUrl)
                .temperature(0.0)
                .maxTokens(maxTokens)
                .timeout(Duration.ofMillis(Math.max(timeoutMs, 1000L)))
                .maxRetries(0)
                .defaultRequestParameters(OpenAiChatRequestParameters.builder()
                        .reasoningEffort("none")
                        .build())
                .build();
    }

    /**
     * 摘要专用模型：温度 0，让同一会话多次整合的结果稳定。
     * 与对话模型分开是为了不把"温度"这种创作参数影响摘要素材。
     */
    @Bean("summaryChatModel")
    public ChatModel summaryChatModel(
            @Value("${memory.summary.temperature:0.0}") double temperature,
            @Value("${memory.summary.max-output-tokens:2000}") int maxOutputTokens) {
        log.info("✅ 摘要模型: provider={}, model={}, temperature={}", provider, modelName, temperature);
        return OpenAiChatModel.builder()
                .apiKey(apiKey)
                .modelName(modelName)
                .baseUrl(baseUrl)
                .temperature(temperature)
                .maxTokens(maxOutputTokens)
                .timeout(Duration.ofSeconds(60))
                .maxRetries(1)
                .build();
    }

    @Bean
    @Primary
    public EmbeddingModel embeddingModel() {
        log.info("✅ 使用本地 BGE 中文 Embedding 模型（免费，无需 API）");
        return new BgeSmallZhV15EmbeddingModel();
    }
}
