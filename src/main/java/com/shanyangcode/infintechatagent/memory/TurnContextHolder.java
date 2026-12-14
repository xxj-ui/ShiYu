package com.shanyangcode.infintechatagent.memory;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 轮上下文的传递。
 *
 * <p>两级查找：线程内 ThreadLocal（控制器建上下文、组装窗口用），以及按 memoryId 的注册表 ——
 * 流式收尾回调（{@code AiServiceStreamingResponseHandler} 的 onCompleteResponse → addToMemory）
 * 跑在模型客户端的线程池上，ThreadLocal 已经丢了，只能按 memoryId 找回来。
 *
 * <p>注册表以 {@code userId:sessionId} 为键，同一会话并发两个流会互相覆盖上下文；轮号由
 * {@code next_turn_seq} 原子分配所以不会串号，单用户本机场景可接受，多用户上线前应改成按请求令牌隔离。
 */
public final class TurnContextHolder {

    private static final ThreadLocal<TurnContext> HOLDER = new ThreadLocal<>();
    private static final Map<String, TurnContext> BY_MEMORY_ID = new ConcurrentHashMap<>();

    private TurnContextHolder() {
    }

    public static void set(TurnContext context) {
        HOLDER.set(context);
        if (context != null) {
            BY_MEMORY_ID.put(context.memoryId(), context);
        }
    }

    public static TurnContext get() {
        return HOLDER.get();
    }

    /** 跨线程场景（流式回调）用：线程内没有就按 memoryId 找 */
    public static TurnContext get(String memoryId) {
        TurnContext local = HOLDER.get();
        if (local != null) {
            return local;
        }
        return BY_MEMORY_ID.get(memoryId);
    }

    public static void clear() {
        TurnContext local = HOLDER.get();
        if (local != null) {
            BY_MEMORY_ID.remove(local.memoryId());
        }
        HOLDER.remove();
    }

    /**
     * 只解绑线程内上下文，保留按 memoryId 的注册表。
     *
     * <p>用于「临时借用上下文」的场景：工具在模型客户端的线程上执行，执行前按 memoryId 把上下文
     * 借给这个线程，执行完必须只清线程内那一份 —— 直接调 {@link #clear()} 会把注册表里的也删掉，
     * 流式收尾时 {@code WindowChatMemory} 再按 memoryId 找回来就找不到了。
     */
    public static void unbind() {
        HOLDER.remove();
    }

    /** 显式绑定到当前线程（不动注册表以外的语义） */
    public static void bind(TurnContext context) {
        if (context != null) {
            HOLDER.set(context);
        }
    }

    /** 流式收尾在别的线程上跑，拿不到线程内上下文，按 memoryId 精确清理 */
    public static void clear(String memoryId) {
        HOLDER.remove();
        if (memoryId != null) {
            BY_MEMORY_ID.remove(memoryId);
        }
    }
}
