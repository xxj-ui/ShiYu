package com.shanyangcode.infintechatagent.memory.window;

import java.util.List;

/**
 * 窗口组装结果。
 *
 * @param messages     进入窗口的消息，按 seq 升序；只含 user 行与纯文本 ai 行
 * @param turns        纳入的轮数
 * @param firstSeq     窗口首条消息的 seq（用于判断"前面是否还有被裁掉的轮次"）
 * @param droppedTurns 因预算被丢弃的轮数
 * @param bytes        窗口内容的 UTF-8 字节数
 */
public record WindowResult(List<StoredMessage> messages, int turns, long firstSeq,
                           int droppedTurns, int bytes) {

    public WindowResult {
        messages = List.copyOf(messages);
    }

    public static WindowResult empty() {
        return new WindowResult(List.of(), 0, 0L, 0, 0);
    }

    public boolean isEmpty() {
        return messages.isEmpty();
    }

    /** 窗口是否覆盖到会话开头（false 表示前面有轮次被裁掉） */
    public boolean coversBeginning() {
        return droppedTurns == 0;
    }
}
