package com.shanyangcode.infintechatagent.agent;

/**
 * Agent基础接口
 */
public interface Agent {

    /**
     * 执行Agent任务
     * @param memoryId 会话记忆 ID，格式 {@code userId:sessionId}，由入口层统一构造
     * @param input 输入内容
     * @return 执行结果
     */
    String execute(String memoryId, String input);

    /**
     * 获取Agent名称
     * @return Agent名称
     */
    String getAgentName();
}
