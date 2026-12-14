package com.shanyangcode.infintechatagent.memory.summary;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shanyangcode.infintechatagent.config.MemoryProperties;

import java.util.Set;

/**
 * 摘要结果校验：结构、长度、轮号来源。
 *
 * <p>任何一条不满足就整份作废 —— 不做"截断后保存"，因为截断后的摘要是无法判断真假的半成品，
 * 而旧摘要还在库里，保留旧值比存一份坏数据安全。
 */
public final class SummaryValidator {

    private SummaryValidator() {
    }

    /** reason 为 null 表示通过 */
    public record Result(SummaryPayload payload, String reason) {
        public boolean ok() {
            return payload != null;
        }
    }

    public static Result validate(String raw, Set<Integer> allowedTurns,
                                  MemoryProperties.Summary config, ObjectMapper mapper) {
        SummaryPayload payload = SummaryPayload.parse(raw, mapper);
        if (payload == null) {
            return new Result(null, "输出不是合法 JSON");
        }
        if (payload.synopsis() == null || payload.synopsis().isBlank()) {
            return new Result(null, "synopsis 为空");
        }
        if (payload.synopsis().length() > config.getSynopsisMaxChars()) {
            return new Result(null, "synopsis 超过 " + config.getSynopsisMaxChars() + " 字");
        }
        if (payload.keyPoints().size() > config.getKeyPointsMax()) {
            return new Result(null, "要点超过 " + config.getKeyPointsMax() + " 条");
        }
        for (SummaryPayload.KeyPoint point : payload.keyPoints()) {
            if (point.text() == null || point.text().isBlank()) {
                return new Result(null, "要点文本为空");
            }
            if (point.text().length() > config.getItemMaxChars()) {
                return new Result(null, "要点文本超过 " + config.getItemMaxChars() + " 字");
            }
            if (point.turnNo() == null || !allowedTurns.contains(point.turnNo())) {
                return new Result(null, "要点引用了输入中不存在的轮号：" + point.turnNo());
            }
        }
        if (payload.pendingWork().size() > config.getPendingWorkMax()) {
            return new Result(null, "待办超过 " + config.getPendingWorkMax() + " 条");
        }
        for (String item : payload.pendingWork()) {
            if (item == null || item.isBlank()) {
                return new Result(null, "待办文本为空");
            }
            if (item.length() > config.getItemMaxChars()) {
                return new Result(null, "待办文本超过 " + config.getItemMaxChars() + " 字");
            }
        }
        if (payload.toPromptText(Integer.MAX_VALUE).length() > config.getMaxChars()) {
            return new Result(null, "渲染后超过注入预算 " + config.getMaxChars() + " 字");
        }
        return new Result(payload, null);
    }
}
