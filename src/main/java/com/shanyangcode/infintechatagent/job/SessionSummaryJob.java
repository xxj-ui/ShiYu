package com.shanyangcode.infintechatagent.job;

import com.shanyangcode.infintechatagent.persist.service.SessionSummaryService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 会话摘要定时任务。
 *
 * <p>两个触发条件（空闲 ≥30 分钟 / 距上次摘要 ≥20 轮）在 SQL 里用或关系表达，
 * 这里只负责每分钟跑一次并把异常吃掉 —— 定时任务抛异常会静默停掉后续调度。
 *
 * <p>为什么不做成"回答后立即生成"：摘要要读完整个会话、还要调一次模型，
 * 塞在请求路径里会直接推高用户感受到的延迟。
 */
@Component
@Slf4j
public class SessionSummaryJob {

    private final SessionSummaryService sessionSummaryService;

    public SessionSummaryJob(SessionSummaryService sessionSummaryService) {
        this.sessionSummaryService = sessionSummaryService;
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    public void summarizeSessions() {
        try {
            int processed = sessionSummaryService.runBatch();
            if (processed > 0) {
                log.info("summary job done processed={}", processed);
            }
        } catch (Exception e) {
            log.error("摘要任务异常（下一轮重试）", e);
        }
    }
}
