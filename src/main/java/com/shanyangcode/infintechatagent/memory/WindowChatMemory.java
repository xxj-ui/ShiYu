package com.shanyangcode.infintechatagent.memory;

import com.shanyangcode.infintechatagent.guardrail.OutputGuard;
import com.shanyangcode.infintechatagent.memory.env.EnvironmentNote;
import com.shanyangcode.infintechatagent.memory.window.StoredMessage;
import com.shanyangcode.infintechatagent.memory.window.WindowAssembler;
import com.shanyangcode.infintechatagent.memory.window.WindowParams;
import com.shanyangcode.infintechatagent.memory.window.WindowResult;
import com.shanyangcode.infintechatagent.memory.window.WindowSnapshotCache;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.memory.ChatMemory;
import lombok.extern.slf4j.Slf4j;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 短期记忆的 ChatMemory 实现：窗口来自数据库（Redis 只做快照），本轮消息先进内存缓冲。
 *
 * <p><b>实例无状态</b>：LangChain4j 会按 memoryId 缓存 ChatMemory 实例，同一个会话的第二轮拿到的
 * 是第一轮那个对象。所以轮上下文不能存在字段里，必须每次调用时通过 {@link #ctxSupplier} 取当前轮
 * （控制器在请求线程里放好 {@link TurnContextHolder}）；窗口缓存也挂在轮上下文上。
 *
 * <p>一次请求内的调用关系：
 * <ul>
 *   <li>{@link #add} 只把消息追加进缓冲，不写库、不改窗口；</li>
 *   <li>{@link #messages} 首次调用时落本轮提问，然后返回「已完成轮的窗口 + 本轮缓冲 + 环境说明」；</li>
 *   <li>轮末由 {@code ChatTurnService.finish} 用 {@code ctx.window()} + {@code buffer.replayableMessages()} 写快照。</li>
 * </ul>
 *
 * <p>环境说明只拼在返回的副本上：既不进数据库，也不进缓存快照。
 */
@Slf4j
public final class WindowChatMemory implements ChatMemory {

    private final String memoryId;
    private final Supplier<TurnContext> ctxSupplier;
    private final WindowSnapshotCache cache;
    private final WindowParams params;
    private final WindowAssembler assembler;
    private final Function<TurnContext, List<StoredMessage>> historyLoader;
    private final Consumer<TurnContext> userPersister;

    public WindowChatMemory(String memoryId,
                            Supplier<TurnContext> ctxSupplier,
                            WindowSnapshotCache cache,
                            WindowParams params,
                            Function<TurnContext, List<StoredMessage>> historyLoader,
                            Consumer<TurnContext> userPersister) {
        this.memoryId = memoryId;
        this.ctxSupplier = ctxSupplier;
        this.cache = cache;
        this.params = params;
        this.assembler = new WindowAssembler(params);
        this.historyLoader = historyLoader;
        this.userPersister = userPersister;
    }

    @Override
    public Object id() {
        return memoryId;
    }

    @Override
    public void add(ChatMessage message) {
        TurnContext ctx = currentContext();
        ChatMessage toStore = message;
        // 输出护栏：最终 AiMessage 落进缓冲前净化一次（不带工具调用的才处理），
        // 保证用户看到的 = 落库/进窗口的 = 下一轮回放的
        if (message instanceof AiMessage ai
                && ai.text() != null && !ai.text().isBlank()
                && !ai.hasToolExecutionRequests()) {
            String safe = OutputGuard.sanitize(ai.text(), ctx, OutputGuard.lastUserText(ctx)).text();
            if (!safe.equals(ai.text())) {
                toStore = AiMessage.from(safe);
            }
        }
        ctx.getBuffer().add(toStore);
    }

    @Override
    public List<ChatMessage> messages() {
        TurnContext ctx = currentContext();
        List<StoredMessage> window = windowOfCompletedTurns(ctx);
        persistUserOnce(ctx);

        List<ChatMessage> combined = new ArrayList<>(window.size() + ctx.getBuffer().size());
        for (StoredMessage message : window) {
            combined.add(toChatMessage(message));
        }
        combined.addAll(ctx.getBuffer().messages());

        String note = EnvironmentNote.render(ctx.getEnv(), Instant.now());
        return appendNoteToLastUser(combined, note);
    }

    @Override
    public void clear() {
        TurnContext ctx = currentContext();
        cache.evict(ctx.getUserId(), ctx.getSessionId());
        ctx.attachWindow(null);
    }

    private TurnContext currentContext() {
        // 流式收尾回调跑在模型客户端的线程池上，ThreadLocal 会丢，所以按 memoryId 兜底查找
        TurnContext ctx = ctxSupplier.get();
        if (ctx == null) {
            ctx = TurnContextHolder.get(memoryId);
        }
        if (ctx == null) {
            throw new IllegalStateException("缺少轮上下文，memoryId=" + memoryId
                    + "（控制器必须在调用模型前建立 TurnContext）");
        }
        return ctx;
    }

    /** 命中缓存或回源数据库；本轮内只算一次（挂在轮上下文上，因为记忆实例会被复用） */
    private List<StoredMessage> windowOfCompletedTurns(TurnContext ctx) {
        if (ctx.window() != null) {
            return ctx.window();
        }
        String key = WindowSnapshotCache.key(ctx.getUserId(), ctx.getSessionId());
        List<StoredMessage> cached = cache.get(key, ctx.getVersion(), params.fingerprint());
        if (cached != null) {
            ctx.attachWindow(cached);
            log.info("window hit version={} messages={} key={}", ctx.getVersion(), cached.size(), key);
            return ctx.window();
        }

        List<StoredMessage> rows = historyLoader.apply(ctx);
        WindowResult result = assembler.assemble(rows);
        cache.put(key, ctx.getVersion(), params.fingerprint(), result.messages(), cache.ttlSeconds());
        ctx.attachWindow(result.messages());
        log.info("window assembled version={} bytes={} turns={} dropped={} hit=false",
                ctx.getVersion(), result.bytes(), result.turns(), result.droppedTurns());
        return ctx.window();
    }

    private void persistUserOnce(TurnContext ctx) {
        if (ctx.isUserPersisted() || ctx.getBuffer().size() == 0) {
            return;
        }
        try {
            userPersister.accept(ctx);
            ctx.markUserPersisted();
        } catch (Exception e) {
            // 数据库已开始抖动，但模型调用即将发生：记错误日志继续，不让整轮崩在组装阶段
            log.error("本轮提问落库失败（继续回答，该轮可能不进历史）session={}, turn={}: {}",
                    ctx.getSessionId(), ctx.getTurnNo(), e.getMessage());
        }
    }

    private static ChatMessage toChatMessage(StoredMessage message) {
        return message.isUser() ? UserMessage.from(message.content()) : AiMessage.from(message.content());
    }

    /** 复制一份，把环境说明拼到最后一条 user 消息末尾；入参列表与缓冲都不被修改 */
    private static List<ChatMessage> appendNoteToLastUser(List<ChatMessage> messages, String note) {
        int target = -1;
        for (int i = messages.size() - 1; i >= 0; i--) {
            if (messages.get(i) instanceof UserMessage) {
                target = i;
                break;
            }
        }
        if (target < 0 || note == null || note.isBlank()) {
            return messages;
        }
        List<ChatMessage> copy = new ArrayList<>(messages);
        UserMessage original = (UserMessage) copy.get(target);
        copy.set(target, UserMessage.from(original.singleText() + "\n" + note));
        return copy;
    }
}
