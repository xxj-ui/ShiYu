import { useCallback, useEffect, useRef, useState } from 'react';
import MessageRow from './MessageRow.jsx';
import Composer from './Composer.jsx';

/** 距离底部多少像素以内算「用户还贴着底部」 */
const STICK_THRESHOLD = 48;

/**
 * 右侧主区：标题栏 + 消息列表 + 输入区。
 *
 * streamingText 不为 null 时，说明正在流式接收：把最后一条 AI 消息的文本
 * 换成 streamingText 渲染（避免每个 chunk 都改整个 sessions 数组）。
 *
 * 滚动策略（关键）：流式期间不能无条件吸底，否则每个 token 都会把用户上翻的
 * 位置拉回底部，历史消息完全看不了。这里用 stickRef 记录「是否贴着底部」：
 *   - 贴底 → 新内容到达时跟随滚动
 *   - 用户主动上翻 → 立刻脱钩，保持当前位置，右下出现「↓ 最新」按钮
 *   - 回到接近底部 / 点按钮 / 新消息 / 切会话 / 清空 → 重新吸底
 * 写 scrollTop 走 requestAnimationFrame 合并，同一帧最多滚一次。
 */
export default function ChatPanel({
  session,
  endpoint,
  streamingText,
  sending,
  onSend,
  onClear,
}) {
  const chatRef = useRef(null);
  const stickRef = useRef(true);
  const rafRef = useRef(0);
  const [showJump, setShowJump] = useState(false);

  const messages = session?.messages ?? [];
  const sessionId = session?.sessionId ?? null;
  const lastAiIndex = (() => {
    for (let i = messages.length - 1; i >= 0; i -= 1) {
      if (messages[i].role === 'ai') return i;
    }
    return -1;
  })();

  /** 合并同一帧内的多次请求；滚到哪以执行时的真实高度为准 */
  const scrollToBottom = useCallback(() => {
    if (rafRef.current) return;
    rafRef.current = requestAnimationFrame(() => {
      rafRef.current = 0;
      const el = chatRef.current;
      if (el) el.scrollTop = el.scrollHeight;
    });
  }, []);

  /** 只在状态真的翻转时 setState，避免滚动过程中高频重渲染 */
  const markStick = useCallback((stick) => {
    stickRef.current = stick;
    const next = !stick;
    setShowJump((prev) => (prev === next ? prev : next));
  }, []);

  const handleScroll = useCallback(() => {
    const el = chatRef.current;
    if (!el) return;
    const distance = el.scrollHeight - el.scrollTop - el.clientHeight;
    markStick(distance <= STICK_THRESHOLD);
  }, [markStick]);

  /** 上滚的第一下就脱钩，不用等滚过阈值，手感更跟手 */
  const handleWheel = useCallback(
    (e) => {
      if (e.deltaY >= 0 || !stickRef.current) return;
      const el = chatRef.current;
      // 内容还没撑出滚动条时上滚没有意义，不脱钩
      if (!el || el.scrollHeight - el.clientHeight < STICK_THRESHOLD * 2) return;
      markStick(false);
    },
    [markStick]
  );

  const jumpToLatest = useCallback(() => {
    markStick(true);
    const el = chatRef.current;
    if (el) el.scrollTop = el.scrollHeight;
  }, [markStick]);

  // 切会话 / 新消息 / 清空：强制回到底部
  useEffect(() => {
    markStick(true);
    scrollToBottom();
  }, [sessionId, messages.length, markStick, scrollToBottom]);

  // 流式增量与收尾：只有用户还贴底才跟随
  useEffect(() => {
    if (!stickRef.current) return;
    scrollToBottom();
  }, [streamingText, sending, scrollToBottom]);

  useEffect(
    () => () => {
      if (rafRef.current) cancelAnimationFrame(rafRef.current);
    },
    []
  );

  return (
    <main className="main">
      <div className="main-header">
        <div className="main-title">
          <h1>{session ? session.title : '当前会话'}</h1>
          <div className="sub">
            {session ? `sessionId：${session.sessionId}` : 'sessionId：-'}
          </div>
        </div>
        <div className="header-actions">
          <button
            type="button"
            className="btn danger"
            title="清空当前会话消息"
            disabled={!session || sending}
            onClick={onClear}
          >
            清空消息
          </button>
        </div>
      </div>

      <div className="chat-scroll-area">
        <div
          className="chat"
          ref={chatRef}
          onScroll={handleScroll}
          onWheel={handleWheel}
        >
          {!session && (
            <div className="empty-hint welcome">
              <div className="welcome-title">欢迎 👋</div>
              <div className="welcome-body">
                左侧新建一个会话，然后在下方输入问题并发送。
                <br />
                会自动请求你的后端：<span className="pill">{endpoint}</span>
              </div>
            </div>
          )}

          {session && messages.length === 0 && (
            <div className="empty-hint welcome">
              <div className="welcome-title">开始提问 👇</div>
              <div className="welcome-body">
                在下方输入问题并发送，会自动请求 <span className="pill">{endpoint}</span>
                <br />
                回答会按后端返回的内容逐块填充，期间按钮显示“发送中...”。
                <br />
                想回看上面的内容直接往上滚，回答继续生成也不会把你拉回底部。
              </div>
            </div>
          )}

          {session &&
            messages.map((message, index) => {
              const isStreamingTarget =
                sending && index === lastAiIndex && streamingText !== null;
              return (
                <MessageRow
                  key={`${message.role}-${message.ts}-${index}`}
                  message={
                    isStreamingTarget ? { ...message, text: streamingText } : message
                  }
                  streaming={isStreamingTarget}
                />
              );
            })}
        </div>

        {showJump && (
          <button
            type="button"
            className="btn small jump-latest"
            title="回到最新消息"
            onClick={jumpToLatest}
          >
            ↓ 最新
          </button>
        )}
      </div>

      <Composer sending={sending} onSend={onSend} />
    </main>
  );
}
