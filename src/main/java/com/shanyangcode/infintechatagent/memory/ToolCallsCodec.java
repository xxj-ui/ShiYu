package com.shanyangcode.infintechatagent.memory;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.agent.tool.ToolExecutionRequest;

import java.util.List;

/**
 * 工具调用请求与 JSON 之间的编解码。
 *
 * <p>存的是 {@code [{"id","name","arguments"}]}，只落库、不回放：窗口组装时带 tool_calls 的 ai 行
 * 会被跳过（协议要求 tool 行紧跟 assistant 且 tool_call_id 匹配，库里重建不出合法配对）。
 *
 * <p>放在 memory 层而不是 persist 层：persist 层刻意不依赖 LangChain4j（见
 * {@code ChatMessagePersistService} 的注释），转换留在产生消息的这一侧。
 */
public final class ToolCallsCodec {

    /** 落库结构，字段名进 JSON，改动等于改存库格式 */
    public record Call(String id, String name, String arguments) {
    }

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private ToolCallsCodec() {
    }

    /** 没有工具调用时返回 null（库里存 NULL 而不是 "[]"，便于区分"没调"和"调了零个"） */
    public static String encode(List<ToolExecutionRequest> requests) {
        if (requests == null || requests.isEmpty()) {
            return null;
        }
        List<Call> calls = requests.stream()
                .map(r -> new Call(r.id(), r.name(), r.arguments()))
                .toList();
        try {
            return MAPPER.writeValueAsString(calls);
        } catch (Exception e) {
            throw new IllegalStateException("工具调用序列化失败", e);
        }
    }

    /** 解析失败或为空返回空列表 —— 审计字段坏掉不该影响窗口组装 */
    public static List<Call> decode(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<Call> calls = MAPPER.readValue(json, new TypeReference<List<Call>>() {
            });
            return calls == null ? List.of() : calls;
        } catch (Exception e) {
            return List.of();
        }
    }

    /** 判断一条 ai 行是否"带工具调用"，用于窗口组装时跳过 */
    public static boolean hasToolCalls(String json) {
        return !decode(json).isEmpty();
    }
}
