package com.shanyangcode.infintechatagent.agent;

import com.shanyangcode.infintechatagent.ai.AiChat;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 推理Agent - 负责对话和推理
 */
@Component
@Slf4j
public class ReasoningAgent implements Agent {

    @Resource
    private AiChat aiChat;

    @Override
    public String execute(String memoryId, String input) {
        log.info("[ReasoningAgent] 执行推理，memoryId: {}, input: {}", memoryId, input);
        // memoryId 由入口层按 userId:sessionId 构造，这里不再自己拼 "0:" + sessionId，
        // 否则同一个会话在多 Agent 入口和 /chat 入口会写成两份互不可见的记忆，
        // 落库时 user_id 也会一律记成 0
        String result = aiChat.chat(memoryId, input);
        log.info("[ReasoningAgent] 推理完成");
        return result;
    }

    @Override
    public String getAgentName() {
        return "ReasoningAgent";
    }
}
