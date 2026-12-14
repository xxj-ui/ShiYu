package com.shanyangcode.infintechatagent.persist.dto;

import lombok.Data;

import java.time.OffsetDateTime;

/**
 * 摘要任务的候选会话。由 {@code chat_session} 直接查出，供 Job 判断与领取。
 */
@Data
public class SummaryCandidate {

    private Long userId;

    private Long sessionId;

    /** 已完成轮数 */
    private Integer completedTurn;

    /** 摘要已覆盖到的轮次 */
    private Integer summaryUpdatedTurn;

    private Integer summaryRevision;

    private OffsetDateTime lastActiveAt;

    /** 距上次摘要新增了多少轮 */
    public int pendingTurns() {
        int completed = completedTurn == null ? 0 : completedTurn;
        int covered = summaryUpdatedTurn == null ? 0 : summaryUpdatedTurn;
        return Math.max(0, completed - covered);
    }
}
