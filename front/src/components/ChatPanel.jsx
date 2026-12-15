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
 *
 * 发送后定位到刚发出的那条用户消息（而不是一律滚到底）：长会话里用户可能正翻在
 * 上面读历史，发完必须能看到自己问了什么；该消息顶端对齐视口，回答在其下方展开。
 * 若定位后距底部已在阈值内，handleScroll 会把 stick 重新置 true，流式继续跟随。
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
  /** 流式回答时是否自动跟随底部：发送那一刻起为 false，用户点「↓ 最新」或自己滚到底才恢复 */
  const followRef = useRef(true);
  /** 程序滚动期间忽略 scroll 事件对 followRef 的改写，避免「定位到自己消息」被当作用户回到最新 */
  const programmaticRef = useRef(false);
  const rafRef = useRef(0);
  const pendingScrollRef = useRef(null);
  const prevRef = useRef({ sessionId: null, userCount: 0 });
  const menuWrapRef = useRef(null);
  const [showJump, setShowJump] = useState(false);
  const [menuOpen, setMenuOpen] = useState(false);

  const messages = session?.messages ?? [];
  const sessionId = session?.sessionId ?? null;
  const userCount = messages.reduce((n, m) => n + (m.role === 'user' ? 1 : 0), 0);
  const lastAiIndex = (() => {
    for (let i = messages.length - 1; i >= 0; i -= 1) {
      if (messages[i].role === 'ai') return i;
    }
    return -1;
  })();

  /**
   * 合并同一帧内的多次请求；滚到哪以执行时的真实高度为准。
   * 只保留最后一个任务：同一帧里先 schedule 到底、再 schedule 到用户消息时以后者为准。
   */
  const scheduleScroll = useCallback((job) => {
    pendingScrollRef.current = job;
    if (rafRef.current) return;
    rafRef.current = requestAnimationFrame(() => {
      rafRef.current = 0;
      const run = pendingScrollRef.current;
      pendingScrollRef.current = null;
      if (!run) return;
      programmaticRef.current = true;
      run(chatRef.current);
      // 下一帧才放开：滚动事件在本帧渲染更新里派发，晚于它的回调才算用户自己的滚动
      requestAnimationFrame(() => {
        programmaticRef.current = false;
      });
    });
  }, []);

  /** 滚到底（最新一条） */
  const scrollToBottom = useCallback(() => {
    scheduleScroll((el) => {
      if (el) el.scrollTop = el.scrollHeight;
    });
  }, [scheduleScroll]);

  /** 滚到用户刚发出的那条消息：顶端对齐视口（留 12px 呼吸），已可见则不动 */
  const scrollToLastUser = useCallback(() => {
    scheduleScroll((el) => {
      if (!el) return;
      const rows = el.querySelectorAll('.msg.user');
      const last = rows[rows.length - 1];
      if (!last) {
        el.scrollTop = el.scrollHeight;
        return;
      }
      const delta = last.getBoundingClientRect().top - el.getBoundingClientRect().top - 12;
      if (delta > 0) el.scrollTop += delta;
    });
  }, [scheduleScroll]);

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
    // 只有用户自己滚到底才恢复流式跟随；程序滚动（发送定位 / 回到底部）不算
    if (!programmaticRef.current) {
      followRef.current = distance <= STICK_THRESHOLD;
    }
  }, [markStick]);

  /** 上滚的第一下就脱钩，不用等滚过阈值，手感更跟手 */
  const handleWheel = useCallback(
    (e) => {
      if (e.deltaY >= 0 || !stickRef.current) return;
      const el = chatRef.current;
      // 内容还没撑出滚动条时上滚没有意义，不脱钩
      if (!el || el.scrollHeight - el.clientHeight < STICK_THRESHOLD * 2) return;
      followRef.current = false;
      markStick(false);
    },
    [markStick]
  );

  const jumpToLatest = useCallback(() => {
    followRef.current = true;
    markStick(true);
    const el = chatRef.current;
    if (el) el.scrollTop = el.scrollHeight;
  }, [markStick]);

  // 切会话 / 清空 → 回到底部并恢复跟随；用户新发了一条 → 只定位到他这条，回答生成期间不自动滚
  useEffect(() => {
    const prev = prevRef.current;
    prevRef.current = { sessionId, userCount };
    const sentNewMessage = prev.sessionId === sessionId && userCount > prev.userCount;
    if (sentNewMessage) {
      followRef.current = false;
      scrollToLastUser();
      return;
    }
    followRef.current = true;
    markStick(true);
    scrollToBottom();
  }, [sessionId, messages.length, userCount, markStick, scrollToBottom, scrollToLastUser]);

  // 流式增量：只有用户主动要跟随（点「↓ 最新」或自己滚到底）才滚；否则只刷新离底状态
  useEffect(() => {
    if (followRef.current) {
      scrollToBottom();
      return;
    }
    const el = chatRef.current;
    if (!el) return;
    const distance = el.scrollHeight - el.scrollTop - el.clientHeight;
    markStick(distance <= STICK_THRESHOLD);
  }, [streamingText, sending, scrollToBottom, markStick]);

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
      // 必须复位：StrictMode 下开发模式会 mount→unmount→mount，只取消不复位的话
      // rafRef 永远是旧 id，之后每次 scheduleScroll 都在第一行提前 return，自动滚动永久失效
      rafRef.current = 0;
      pendingScrollRef.current = null;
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
