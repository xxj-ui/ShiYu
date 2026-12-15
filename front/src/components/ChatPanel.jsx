import { useCallback, useEffect, useRef, useState } from 'react';
import MessageRow from './MessageRow.jsx';
import Composer from './Composer.jsx';
import { DotsIcon, MenuIcon } from './icons.jsx';

/** 距离底部多少像素以内算「用户还贴着底部」 */
const STICK_THRESHOLD = 48;

const SUGGESTIONS = [
  { label: '退货运费谁承担？', q: '退货运费谁承担？' },
  { label: '七天无理由退货怎么算？', q: '七天无理由退货怎么算？' },
  { label: '发票怎么开？', q: '发票怎么开？' },
  { label: '配送范围与时效', q: '配送范围与时效是怎样的？' },
];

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
  streamingText,
  sending,
  onSend,
  onStop,
  onClear,
  onOpenInfo,
  onOpenDrawer,
  onBusy,
}) {
  const chatRef = useRef(null);
  const stickRef = useRef(true);
  const rafRef = useRef(0);
  const menuWrapRef = useRef(null);
  const [showJump, setShowJump] = useState(false);
  const [menuOpen, setMenuOpen] = useState(false);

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

  // 切会话时收起菜单
  useEffect(() => {
    setMenuOpen(false);
  }, [sessionId]);

  // 菜单：点外面或按 Esc 关闭
  useEffect(() => {
    if (!menuOpen) return undefined;
    const handleDown = (e) => {
      if (menuWrapRef.current && !menuWrapRef.current.contains(e.target)) setMenuOpen(false);
    };
    const handleKey = (e) => {
      if (e.key === 'Escape') setMenuOpen(false);
    };
    document.addEventListener('mousedown', handleDown);
    document.addEventListener('keydown', handleKey);
    return () => {
      document.removeEventListener('mousedown', handleDown);
      document.removeEventListener('keydown', handleKey);
    };
  }, [menuOpen]);

  useEffect(
    () => () => {
      if (rafRef.current) cancelAnimationFrame(rafRef.current);
    },
    []
  );

  const showWelcome = !session || messages.length === 0;

  return (
    <main className="main">
      <header className="topbar">
        <button
          type="button"
          className="icon-btn menu-btn"
          aria-label="打开会话列表"
          onClick={onOpenDrawer}
        >
          <MenuIcon />
        </button>
        <h1 className="topbar-title">{session ? session.title : '拾语客服'}</h1>
        <div className="topbar-actions" ref={menuWrapRef}>
          <button
            type="button"
            className="icon-btn"
            aria-label="会话操作"
            aria-haspopup="menu"
            aria-expanded={menuOpen}
            onClick={() => setMenuOpen((v) => !v)}
          >
            <DotsIcon />
          </button>
          {menuOpen && (
            <div className="menu" role="menu">
              <button
                type="button"
                className="menu-item"
                role="menuitem"
                onClick={() => {
                  setMenuOpen(false);
                  onClear();
                }}
              >
                清空当前会话
              </button>
              <button
                type="button"
                className="menu-item"
                role="menuitem"
                onClick={() => {
                  setMenuOpen(false);
                  onOpenInfo();
                }}
              >
                会话信息
              </button>
            </div>
          )}
        </div>
      </header>

      <div className="chat-wrap">
        <div
          className="chat"
          ref={chatRef}
          onScroll={handleScroll}
          onWheel={handleWheel}
          role="log"
          aria-live="polite"
          aria-label="对话内容"
        >
          <div className="thread">
            {showWelcome ? (
              <div className="welcome">
                <div className="welcome-eyebrow">拾语 · 智能客服</div>
                <h2>有什么可以帮你？</h2>
                <p>
                  我会依据知识库回答产品、政策与售后流程问题，也可以帮你查订单、登记售后工单。涉及金额争议与责任判定的事项，会如实告诉你该走哪个人工渠道。
                </p>
                <div className="chips">
                  {SUGGESTIONS.map((item) => (
                    <button
                      key={item.label}
                      type="button"
                      className="chip"
                      onClick={() => onSend(item.q)}
                    >
                      {item.label}
                    </button>
                  ))}
                </div>
              </div>
            ) : (
              messages.map((message, index) => {
                const isStreamingTarget = sending && index === lastAiIndex && streamingText !== null;
                return (
                  <MessageRow
                    key={`${message.role}-${message.ts}-${index}`}
                    message={
                      isStreamingTarget ? { ...message, text: streamingText } : message
                    }
                    streaming={isStreamingTarget}
                  />
                );
              })
            )}
          </div>
        </div>

        {showJump && (
          <button
            type="button"
            className="jump-latest"
            title="回到最新消息"
            onClick={jumpToLatest}
          >
            ↓ 最新
          </button>
        )}
      </div>

      <Composer sending={sending} onSend={onSend} onStop={onStop} onBusy={onBusy} />
    </main>
  );
}
