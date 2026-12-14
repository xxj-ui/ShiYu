package com.shanyangcode.infintechatagent.memory.profile;

import com.shanyangcode.infintechatagent.config.MemoryProperties;
import com.shanyangcode.infintechatagent.tool.ProfileTool;
import dev.langchain4j.agent.tool.P;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 白名单一致性单测：yml、代码默认值、{@code @P} 文案三处必须同步。
 *
 * <p>为什么值得单独测：kind 分布在四处（yml / MemoryProperties 默认值 / {@code @Tool} 描述 / 两处 {@code @P}），
 * 只改其中一处会出现"模型看到旧列表 → 传旧 kind → 后端拒绝"的稳定失败，而且只在真实对话里才暴露。
 */
class ProfileKindSyncTest {

    private static final List<String> EXPECTED = List.of("称呼", "答复风格", "沟通偏好", "忌讳", "语言用词");

    @Test
    @DisplayName("kind 白名单三处一致，且已换成客服偏好域")
    void whitelistConsistent() throws Exception {
        List<String> fromYaml = yamlWhitelist();
        List<String> fromDefaults = new MemoryProperties().getProfile().getKindWhitelist();
        List<String> fromAnnotations = annotationKinds();

        assertEquals(EXPECTED, fromYaml, "application.yml 的白名单不是客服域");
        assertEquals(fromYaml, fromDefaults, "MemoryProperties 默认值与 yml 漂移（单测会走默认值）");
        assertEquals(new LinkedHashSet<>(fromYaml), new LinkedHashSet<>(fromAnnotations),
                "ProfileTool 的 @P 取值列表与白名单漂移");
    }

    @Test
    @DisplayName("别名表两边一致，且别名不落在白名单外")
    void aliasesConsistent() {
        MemoryProperties properties = new MemoryProperties();
        Map<String, String> aliases = properties.getProfile().aliasMap();

        assertEquals(properties.getProfile().getKindAliases().size(), aliases.size(), "有别名写法非法（缺 = 或空值）");
        aliases.forEach((alias, kind) ->
                assertEquals(true, EXPECTED.contains(kind), "别名 " + alias + " 指向了白名单外的 " + kind));
    }

    @SuppressWarnings("unchecked")
    private static List<String> yamlWhitelist() {
        try (InputStream in = ProfileKindSyncTest.class.getClassLoader().getResourceAsStream("application.yml")) {
            Map<String, Object> root = new Yaml().load(in);
            Map<String, Object> memory = (Map<String, Object>) root.get("memory");
            Map<String, Object> profile = (Map<String, Object>) memory.get("profile");
            return (List<String>) profile.get("kind-whitelist");
        } catch (Exception e) {
            throw new IllegalStateException("读取 application.yml 失败", e);
        }
    }

    private static List<String> annotationKinds() throws Exception {
        Method save = ProfileTool.class.getMethod("saveProfile", String.class, String.class);
        String text = save.getParameters()[0].getAnnotation(P.class).value();
        String tail = text.substring(text.indexOf('：') + 1);
        return Arrays.stream(tail.split("/")).map(String::trim).filter(value -> !value.isEmpty()).toList();
    }
}
