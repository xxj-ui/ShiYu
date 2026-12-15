package com.shanyangcode.infintechatagent.intent;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** FAQ 精确快答（设计 §3）：加载校验 + 归一化命中 */
class FaqServiceTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    @DisplayName("加载 classpath FAQ，带标点/空白也能命中")
    void hitsAfterNormalization() {
        FaqService service = new FaqService(mapper);

        Optional<FaqService.FaqEntry> hit = service.find("  客服电话是多少？ ");

        assertTrue(hit.isPresent());
        assertEquals("faq-cs-phone", hit.get().id());
        assertTrue(hit.get().answer().contains("400-800-1234"));
    }

    @Test
    @DisplayName("未命中返回空（不模糊匹配）")
    void missesWhenNoExactMatch() {
        FaqService service = new FaqService(mapper);

        assertTrue(service.find("退货运费谁承担").isEmpty());
        assertTrue(service.find("客服").isEmpty());
        assertTrue(service.find("").isEmpty());
        assertTrue(service.find(null).isEmpty());
    }

    @Test
    @DisplayName("归一化后重复的问法 → 启动失败")
    void duplicateQuestionFailsFast() {
        String json = "[{\"id\":\"a\",\"questions\":[\"你好\"],\"answer\":\"hi\"},"
                + "{\"id\":\"b\",\"questions\":[\"你好！\"],\"answer\":\"yo\"}]";

        assertThrows(IllegalStateException.class, () -> new FaqService(mapper, resource(json)));
    }

    @Test
    @DisplayName("空数组 / 空问题 / 空答案 → 启动失败")
    void invalidEntriesFailFast() {
        assertThrows(IllegalStateException.class, () -> new FaqService(mapper, resource("[]")));
        assertThrows(IllegalStateException.class, () -> new FaqService(mapper,
                resource("[{\"id\":\"a\",\"questions\":[],\"answer\":\"hi\"}]")));
        assertThrows(IllegalStateException.class, () -> new FaqService(mapper,
                resource("[{\"id\":\"a\",\"questions\":[\"你好\"],\"answer\":\" \"}]")));
        assertThrows(IllegalStateException.class, () -> new FaqService(mapper,
                resource("[{\"id\":\"a\",\"questions\":[\"   \"],\"answer\":\"hi\"}]")));
    }

    private static ByteArrayResource resource(String json) {
        return new ByteArrayResource(json.getBytes(StandardCharsets.UTF_8));
    }
}
