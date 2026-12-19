package com.shanyangcode.infintechatagent.controller;


import com.shanyangcode.infintechatagent.Monitor.MonitorContext;
import com.shanyangcode.infintechatagent.Monitor.MonitorContextHolder;
import com.shanyangcode.infintechatagent.ai.AiChat;
import com.shanyangcode.infintechatagent.guardrail.OutputGuard;
import com.shanyangcode.infintechatagent.intent.IntentGate;
import com.shanyangcode.infintechatagent.memory.TurnContext;
import com.shanyangcode.infintechatagent.memory.TurnContextHolder;
import com.shanyangcode.infintechatagent.model.dto.ChatRequest;
import com.shanyangcode.infintechatagent.orchestrator.SimpleOrchestrator;
import com.shanyangcode.infintechatagent.persist.service.ChatTurnService;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.SignalType;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

/**
 * AI聊天控制器
 * 提供聊天、流式聊天与多 Agent 入口。
 *
 * <p>原有知识插入接口 {@code POST /insert} 已移除：客服场景下知识库是运营资产，
 * 不提供由模型或匿名调用方发起的写入路径；导入内容请把文件放进 {@code rag.docs-path}，
 * 由增量索引任务自动加载。
 */
@RestController
@Slf4j
public class AiChatController {

    @Resource
    private AiChat aiChat; // AI聊天服务接口

    @Resource
    private SimpleOrchestrator simpleOrchestrator; // 多Agent协调器

    @Resource
    private ChatTurnService chatTurnService; // 轮的开始与结束（分配轮号、落库、写快照）

    @Resource
    private IntentGate intentGate; // 意图识别统一入口：FAQ 快答 → 三路并发识别 → Skill 激活


    /**
     * POST方式聊天接口
     * @param chatRequest 包含会话ID和用户输入的请求对象
     * @return 聊天回复
     */
    @PostMapping("/chat")
    public String chat(@RequestBody ChatRequest chatRequest, HttpServletRequest httpRequest) {
        TurnContext ctx = chatTurnService.begin(chatRequest,
                httpRequest.getHeader("User-Agent"), httpRequest.getHeader("Accept-Language"));
        TurnContextHolder.set(ctx);
        MonitorContextHolder.setContext(MonitorContext.builder()
                .userId(chatRequest.getUserId()).sessionId(chatRequest.getSessionId())
                .traceParent(ctx.getTraceParent()).build());
        boolean ok = false;
        try {
            String prompt = chatRequest.getPrompt();
            // ① FAQ 精确快答：命中直接回答（0 次模型调用），落库后返回
            Optional<String> direct = intentGate.directAnswer(ctx, prompt);
            if (direct.isPresent()) {
                String safe = OutputGuard.sanitize(direct.get(), ctx, prompt).text();
                intentGate.commitDirect(ctx, prompt, safe);
                ok = true;
                return safe;
            }
            // ②③ 三路并发识别 → 候选校验 / Skill 激活；澄清短路时直接返回追问
            Optional<String> clarify = intentGate.prepare(ctx, prompt);
            if (clarify.isPresent()) {
                String safe = OutputGuard.sanitize(clarify.get(), ctx, prompt).text();
                intentGate.commitDirect(ctx, prompt, safe);
                ok = true;
                return safe;
            }
            String answer = aiChat.chat(ctx.memoryId(), prompt);
            String safe = OutputGuard.sanitize(answer, ctx, prompt).text();
            ok = true;
            return safe;
        } finally {
            if (ok) {
                closeTurn(ctx);
            } else {
                abandonTurn(ctx, "同步入口异常");
            }
            MonitorContextHolder.clearContext();
            TurnContextHolder.clear();
        }
    }

    /**
     * POST方式流式聊天接口
     * @param chatRequest 包含会话ID和用户输入的请求对象
     * @return 流式字符串响应
     */
    @PostMapping("/streamChat")
    public ResponseEntity<Flux<String>> streamChat(@RequestBody ChatRequest chatRequest,
                                                   HttpServletRequest httpRequest) {
        // 请求头必须在方法返回前取好：Flux 是订阅时才执行的，那时 request 可能已回收
        String userAgent = httpRequest.getHeader("User-Agent");
        String acceptLanguage = httpRequest.getHeader("Accept-Language");
        MonitorContext context = MonitorContext.builder()
                .userId(chatRequest.getUserId())
                .sessionId(chatRequest.getSessionId())
                .build();

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(new MediaType(MediaType.TEXT_EVENT_STREAM, StandardCharsets.UTF_8));

        Flux<String> flux = Flux.defer(() -> {
            TurnContext ctx = chatTurnService.begin(chatRequest, userAgent, acceptLanguage);
            TurnContextHolder.set(ctx);
            context.setTraceParent(ctx.getTraceParent());
            MonitorContextHolder.setContext(context);
            String prompt = chatRequest.getPrompt();
            Flux<String> body;
            // ① FAQ 精确快答 / ② 识别 + 澄清短路：命中就直接返回单段文本流
            Optional<String> direct = intentGate.directAnswer(ctx, prompt);
            if (direct.isPresent()) {
                String safe = OutputGuard.sanitize(direct.get(), ctx, prompt).text();
                intentGate.commitDirect(ctx, prompt, safe);
                body = Flux.just(safe);
            } else {
                Optional<String> clarify = intentGate.prepare(ctx, prompt);
                if (clarify.isPresent()) {
                    String safe = OutputGuard.sanitize(clarify.get(), ctx, prompt).text();
                    intentGate.commitDirect(ctx, prompt, safe);
                    body = Flux.just(safe);
                } else {
                    // 流式输出护栏：句级 hold-back，边生成边校验后放出
                    body = OutputGuard.guardFlux(aiChat.streamChat(ctx.memoryId(), prompt), ctx, prompt);
                }
            }
            return body.doFinally(signal -> {
                // 只有正常结束才算成功轮；异常/客户端断开不写 ai 行、不推进版本
                if (signal == SignalType.ON_COMPLETE) {
                    closeTurn(ctx);
                } else {
                    abandonTurn(ctx, "流式结束信号=" + signal);
                }
                MonitorContextHolder.clearContext();
                TurnContextHolder.clear(ctx.memoryId());
            });
        });

        return new ResponseEntity<>(flux, headers, org.springframework.http.HttpStatus.OK);
    }


    /**
     * 多Agent协同聊天接口（新增）
     * @param chatRequest 包含会话ID和用户输入的请求对象
     * @return 聊天回复
     */
    @PostMapping("/multiAgentChat")
    public String multiAgentChat(@RequestBody ChatRequest chatRequest, HttpServletRequest httpRequest) {
        TurnContext ctx = chatTurnService.begin(chatRequest,
                httpRequest.getHeader("User-Agent"), httpRequest.getHeader("Accept-Language"));
        TurnContextHolder.set(ctx);
        MonitorContextHolder.setContext(MonitorContext.builder()
                .userId(chatRequest.getUserId())
                .sessionId(chatRequest.getSessionId())
                .traceParent(ctx.getTraceParent())
                .build());
        boolean ok = false;
        try {
            String result = simpleOrchestrator.process(ctx.memoryId(), chatRequest.getPrompt());
            String safe = OutputGuard.sanitize(result, ctx, chatRequest.getPrompt()).text();
            ok = true;
            return safe;
        } finally {
            if (ok) {
                closeTurn(ctx);
            } else {
                abandonTurn(ctx, "多Agent入口异常");
            }
            MonitorContextHolder.clearContext();
            TurnContextHolder.clear();
        }
    }

    /** 轮末正常收尾：写 ai/tool 行、推进版本、刷新快照。失败只记日志，不改变已返回的结果 */
    private void closeTurn(TurnContext ctx) {
        try {
            chatTurnService.finish(ctx);
        } catch (Exception e) {
            log.error("轮末落库失败 session={} turn={}: {}", ctx.getSessionId(), ctx.getTurnNo(), e.getMessage(), e);
        }
    }

    /** 失败/取消：不写 ai 行、不推进版本。提问行留在库里，组装窗口时会被"没有回答的轮"规则排除 */
    private void abandonTurn(TurnContext ctx, String reason) {
        log.warn("轮未完成，跳过落库 session={} turn={} 原因={}", ctx.getSessionId(), ctx.getTurnNo(), reason);
        chatTurnService.recordAbandoned(ctx, reason);
    }
}
