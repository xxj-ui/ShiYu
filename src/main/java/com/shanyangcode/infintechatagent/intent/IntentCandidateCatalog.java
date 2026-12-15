package com.shanyangcode.infintechatagent.intent;

import com.shanyangcode.infintechatagent.intent.model.IntentCandidate;

import java.util.List;

/**
 * 意图候选表（设计 §4.1）。
 *
 * <p>改这里要同步：{@code resources/skills/*}（skill 名必须存在）与 {@code IntentSkillToolProvider.GENERAL_TOOLS}。
 * 启动期由 {@link IntentSkillToolProvider} 校验候选引用的 skill 是否存在。
 */
public final class IntentCandidateCatalog {

    public static final String UNKNOWN = "unknown";

    private static final List<IntentCandidate> CANDIDATES = List.of(
            new IntentCandidate("policy", "政策 / 流程咨询", null,
                    "退换货政策、运费、时效、开票规则等咨询",
                    "不需要订单数据，用知识库检索回答"),
            new IntentCandidate("order", "订单查询", "order",
                    "查询本人订单与物流（订单列表、订单详情）",
                    "需要订单号或时间窗；只能查本人的订单"),
            new IntentCandidate("goods", "商品咨询", "goods",
                    "价格、库存、型号、保修信息",
                    "必须查业务系统，不能引用知识库里的价格"),
            new IntentCandidate("ticket", "售后受理 / 工单进度", "ticket",
                    "创建工单、查询工单进度、转人工",
                    "建单前必须确认；只描述工具返回的状态"),
            new IntentCandidate("chat", "其他 / 闲聊", null,
                    "与客服业务无关的寒暄",
                    "无需工具"),
            new IntentCandidate(UNKNOWN, "无法归类", null,
                    "无法可靠对应当前候选能力",
                    "走现状：全部工具")
    );

    private IntentCandidateCatalog() {
    }

    public static List<IntentCandidate> all() {
        return CANDIDATES;
    }

    public static IntentCandidate find(String id) {
        if (id == null) {
            return null;
        }
        for (IntentCandidate candidate : CANDIDATES) {
            if (candidate.id().equals(id)) {
                return candidate;
            }
        }
        return null;
    }

    /** 给识别 prompt 用的候选清单文本（单一真相：改候选表自动同步到 prompt） */
    public static String promptBlock() {
        StringBuilder sb = new StringBuilder();
        for (IntentCandidate candidate : CANDIDATES) {
            sb.append("- ").append(candidate.id()).append("：").append(candidate.label())
                    .append(" —— ").append(candidate.description());
            if (candidate.boundary() != null && !candidate.boundary().isBlank()) {
                sb.append("（边界：").append(candidate.boundary()).append("）");
            }
            sb.append('\n');
        }
        return sb.toString();
    }
}
