package com.shanyangcode.infintechatagent.intent.model;

/**
 * 意图候选能力（与 skill 一一对应；详见 docs/design/意图识别设计.md §4.1）。
 *
 * @param id          候选 id，识别输出必须落在候选表内
 * @param label       中文名称（给识别 prompt 与日志看）
 * @param skill       激活的技能名；null 表示不需要激活技能（用通用工具即可）
 * @param description 一句话说明
 * @param boundary    边界：什么时候不该选它
 */
public record IntentCandidate(String id, String label, String skill, String description, String boundary) {
}
