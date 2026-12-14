package com.shanyangcode.infintechatagent.memory.summary;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shanyangcode.infintechatagent.config.MemoryProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 摘要校验单测：结构、长度、轮号来源。
 * 对应 openspec "摘要结构受控且可溯源"：任一条不满足就整份作废。
 */
class SummaryValidatorTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final MemoryProperties.Summary config = new MemoryProperties.Summary();
    private final Set<Integer> allowed = Set.of(1, 2, 3, 4, 5);

    private SummaryValidator.Result validate(String json) {
        return SummaryValidator.validate(json, allowed, config, mapper);
    }

    @Test
    @DisplayName("合法输出通过")
    void acceptsValid() {
        String json = """
                {"synopsis":"聊了索引","keyPoints":[{"text":"聚簇索引","turnNo":2}],"pendingWork":["没聊事务"]}
                """;

        assertTrue(validate(json).ok());
    }

    @Test
    @DisplayName("编造轮号整份作废")
    void rejectsInventedTurn() {
        String json = """
                {"synopsis":"s","keyPoints":[{"text":"某结论","turnNo":99}],"pendingWork":[]}
                """;

        SummaryValidator.Result result = validate(json);

        assertFalse(result.ok());
        assertTrue(result.reason().contains("轮号"));
    }

    @Test
    @DisplayName("缺少 synopsis 或为空作废")
    void rejectsBlankSynopsis() {
        assertFalse(validate("{\"synopsis\":\"\",\"keyPoints\":[],\"pendingWork\":[]}").ok());
        assertFalse(validate("{\"keyPoints\":[],\"pendingWork\":[]}").ok());
    }

    @Test
    @DisplayName("要点超过 8 条作废")
    void rejectsTooManyPoints() {
        StringBuilder sb = new StringBuilder("{\"synopsis\":\"s\",\"keyPoints\":[");
        for (int i = 1; i <= 9; i++) {
            sb.append(i == 1 ? "" : ",").append("{\"text\":\"p").append(i).append("\",\"turnNo\":1}");
        }
        sb.append("],\"pendingWork\":[]}");

        assertFalse(validate(sb.toString()).ok());
    }

    @Test
    @DisplayName("要点文本超长作废")
    void rejectsTooLongItem() {
        String json = "{\"synopsis\":\"s\",\"keyPoints\":[{\"text\":\""
                + "字".repeat(config.getItemMaxChars() + 1) + "\",\"turnNo\":1}],\"pendingWork\":[]}";

        assertFalse(validate(json).ok());
    }

    @Test
    @DisplayName("非 JSON 作废")
    void rejectsNonJson() {
        assertFalse(validate("我总结一下：……").ok());
    }
}
