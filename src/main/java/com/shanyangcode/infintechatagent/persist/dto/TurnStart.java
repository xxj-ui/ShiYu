package com.shanyangcode.infintechatagent.persist.dto;

import lombok.Data;

/**
 * 轮开始时的分配结果：冻结版本号（已完成轮数）与本轮轮号。
 *
 * <p>用可写 Bean 而不是 record：MyBatis 通过 setter 映射 {@code RETURNING} 的列别名。
 */
@Data
public class TurnStart {

    /** chat_session.completed_turn，作为窗口缓存的版本号 */
    private Integer version;

    /** 本轮轮号（chat_session.next_turn_seq - 1） */
    private Integer turnNo;
}
