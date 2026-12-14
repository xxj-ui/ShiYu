package com.shanyangcode.infintechatagent.memory.window;

import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * 窗口组装：从"按 seq 升序排列的会话消息"里挑出本轮模型该看到的那一段。
 *
 * <p>纯函数，无 Spring、无 IO、无模型调用，可以直接单测。
 *
 * <p>三条规则：
 * <ol>
 *   <li>按"轮"纳入 —— 一条 user 行开启一轮，到下一条 user 行之前结束；整轮保留或整轮丢弃，
 *       所以窗口首条一定是 user 行，不会出现孤儿 assistant。</li>
 *   <li>只纳入 user 行与纯文本 ai 行；tool 行、带工具调用请求的 ai 行一律跳过（只落库不回放）。</li>
 *   <li>从最新一轮向更早累加 UTF-8 字节，达到 maxBytes 或 maxTurns 即停；至少保留 minTurns 轮，
 *       单轮自身超上限时也保留该轮并记告警。</li>
 * </ol>
 */
@Slf4j
public final class WindowAssembler {

    private final WindowParams params;

    public WindowAssembler(WindowParams params) {
        this.params = params;
    }

    public WindowParams params() {
        return params;
    }

    public WindowResult assemble(List<StoredMessage> ascendingBySeq) {
        if (ascendingBySeq == null || ascendingBySeq.isEmpty()) {
            return WindowResult.empty();
        }

        List<StoredMessage> sorted = new ArrayList<>(ascendingBySeq);
        sorted.sort(Comparator.comparingLong(StoredMessage::seq));

        List<List<StoredMessage>> turns = splitIntoTurns(sorted);
        if (turns.isEmpty()) {
            return WindowResult.empty();
        }

        List<List<StoredMessage>> kept = new ArrayList<>();
        int bytes = 0;

        for (int i = turns.size() - 1; i >= 0; i--) {
            List<StoredMessage> turn = turns.get(i);
            int turnBytes = bytesOf(turn);
            boolean isFirstKeptTurn = kept.isEmpty();

            if (!isFirstKeptTurn) {
                if (kept.size() >= params.maxTurns()) {
                    break;
                }
                if (bytes + turnBytes > params.maxBytes()) {
                    break;
                }
            } else if (turnBytes > params.maxBytes()) {
                log.warn("单轮内容超出窗口上限，保底保留本轮：turnBytes={}, maxBytes={}", turnBytes, params.maxBytes());
            }

            kept.add(turn);
            bytes += turnBytes;
        }

        Collections.reverse(kept);

        List<StoredMessage> messages = new ArrayList<>();
        for (List<StoredMessage> turn : kept) {
            messages.addAll(turn);
        }

        int droppedTurns = turns.size() - kept.size();
        long firstSeq = messages.isEmpty() ? 0L : messages.get(0).seq();
        return new WindowResult(messages, kept.size(), firstSeq, droppedTurns, bytes);
    }

    /**
     * 切轮并过滤：user 行开启新的一轮；轮内只保留 user 与纯文本 ai。
     * 第一条 user 之前的内容（历史遗留的半截轮）直接丢弃。
     */
    private List<List<StoredMessage>> splitIntoTurns(List<StoredMessage> sorted) {
        List<List<StoredMessage>> turns = new ArrayList<>();
        List<StoredMessage> current = null;

        for (StoredMessage message : sorted) {
            if (message.isUser()) {
                current = new ArrayList<>();
                turns.add(current);
                current.add(message);
                continue;
            }
            if (current == null) {
                // 首条 user 之前的孤立消息，丢弃
                continue;
            }
            if (message.isTool() || message.hasToolCalls()) {
                continue;
            }
            if (message.isAi() && isNotBlank(message.content())) {
                current.add(message);
            }
        }
        // 没有 ai 回答的轮 = 失败/取消的轮（提问行会留在库里），不进窗口
        turns.removeIf(turn -> turn.stream().noneMatch(StoredMessage::isAi));
        turns.removeIf(List::isEmpty);
        return turns;
    }

    private int bytesOf(List<StoredMessage> turn) {
        int total = 0;
        for (StoredMessage message : turn) {
            total += message.utf8Bytes();
        }
        return total;
    }

    private static boolean isNotBlank(String text) {
        return text != null && !text.isBlank();
    }
}
