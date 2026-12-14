package com.shanyangcode.infintechatagent;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Tag;

/**
 * 只验证 application.yml 的 spring.config.import 能把项目根目录的 .env 读进来，
 * 并确认各处占位符全部展开成功。
 * <p>
 * 刻意不用 @SpringBootTest：不启动 Web、不建数据源、不连 PG/Redis、不调模型。
 * 工作目录必须是项目根目录（.env 所在位置），Maven surefire 与 IDEA 默认都是。
 */
@Tag("integration")
class EnvImportTest {

    /** 必须有真实值的配置项，与 application.yml 里的占位符一一对应 */
    private static final List<String> REQUIRED_NON_BLANK = List.of(
            "spring.datasource.password",
            "spring.mail.username",
            "spring.mail.password",
            "pgvector.password",
            "ai.model.api-key",
            "langchain4j.community.dashscope.chat-model.api-key",
            "langchain4j.community.dashscope.streaming-chat-model.api-key",
            "langchain4j.community.dashscope.embedding-model.api-key",
            "langchain4j.community.dashscope.rerank-model.api-key",
            "bigmodel.api-key");

    /** 本地 docker 的 redis 没设 requirepass，这项允许为空，但键必须存在 */
    private static final String OPTIONAL_BLANK_KEY = "spring.data.redis.password";

    @Test
    void envFileIsImported() {
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .run(ctx -> {
                    for (String key : REQUIRED_NON_BLANK) {
                        String value = ctx.getEnvironment().getProperty(key);
                        assertNotNull(value, "未解析到配置项: " + key + "（.env 缺失或 spring.config.import 未生效）");
                        assertFalse(value.isBlank(), "配置项为空: " + key);
                        assertFalse(value.startsWith("${"), "占位符未展开: " + key);
                    }

                    assertTrue(ctx.getEnvironment().containsProperty(OPTIONAL_BLANK_KEY),
                            "配置项缺失: " + OPTIONAL_BLANK_KEY);

                    // 4 处 dashscope 占位符指向同一个变量
                    assertEquals(
                            ctx.getEnvironment().getProperty("langchain4j.community.dashscope.chat-model.api-key"),
                            ctx.getEnvironment().getProperty("langchain4j.community.dashscope.rerank-model.api-key"),
                            "同一把 DashScope key 的四处引用应解析成同一个值");
                });
    }
}
