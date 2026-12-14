package com.shanyangcode.infintechatagent.orchestrator;

import com.shanyangcode.infintechatagent.agent.ReasoningAgent;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 简单协调器 —— 薄入口。
 *
 * <p>原先的关键词路由（"查询/了解/什么是/介绍/解释/说明" 命中就预检索）已移除：
 * <ul>
 *   <li>关键词表硬编码靠不住——"帮我看下 Redis 锁怎么续期"一个都不含，直接漏检；</li>
 *   <li>会和 AiServices 的自动检索叠加，同一句话检索两次，token 和延迟都翻倍。</li>
 * </ul>
 *
 * <p>检索现在由模型自主决定：RagTool.retrieve 带有 LangChain4j 的 @Tool，
 * 会被 AiServices 注册成 function calling 工具，ReasoningAgent 调到的 aiChat
 * 在需要时会自己发起检索。
 */
@Service
@Slf4j
public class SimpleOrchestrator {

    @Resource
    private ReasoningAgent reasoningAgent;

    /**
     * 处理用户请求：不再预检索，直接交给推理 Agent。
     *
     * @param memoryId  会话记忆 ID（{@code userId:sessionId}），由 Controller 统一构造，
     *                  保证多 Agent 入口和 /chat 入口读写同一份记忆
     * @param userInput 用户输入
     */
    public String process(String memoryId, String userInput) {
        log.info("[SimpleOrchestrator] 转发给 ReasoningAgent，memoryId: {}", memoryId);
        return reasoningAgent.execute(memoryId, userInput);
    }
}

