import { useCallback, useEffect, useRef, useState } from 'react';
import Sidebar from './components/Sidebar.jsx';
import ChatPanel from './components/ChatPanel.jsx';
import Toast from './components/Toast.jsx';
import { useSessions } from './hooks/useSessions.js';
import { useTheme } from './hooks/useTheme.js';
import { useToast } from './hooks/useToast.js';
import { CHAT_ENDPOINT, sendChatMessage } from './api/chatClient.js';
import { nowTs } from './lib/format.js';

const USER_ID_KEY = 'userId';

/** userId：随机 6 位 + localStorage 持久化（后端按 userId:sessionId 隔离记忆） */
function getOrCreateUserId() {
  const saved = localStorage.getItem(USER_ID_KEY);
  if (saved && /^\d+$/.test(saved)) return Number(saved);
  const id = Math.floor(100000 + Math.random() * 900000);
  try {
    localStorage.setItem(USER_ID_KEY, String(id));
  } catch {
    /* ignore */
  }
  return id;
}

export default function App() {
  const { theme, toggleTheme } = useTheme();
  const { toast, showToast } = useToast();
  const {
    sessions,
    activeId,
    activeSession,
    createSession,
    selectSession,
    deleteSession,
    clearMessages,
    appendMessage,
    setLastAiText,
    nameSessionFromText,
  } = useSessions();

  const [userId] = useState(getOrCreateUserId);
  const [sending, setSending] = useState(false);
  const [streamingText, setStreamingText] = useState(null);
  const controllerRef = useRef(null);
  const ensuredRef = useRef(false);

  // 首次进入：没有会话就自动建一个（对齐旧版行为）
  // 用 ref 兜住 StrictMode 下 effect 被执行两次，避免一次打开就冒出两个空会话
  useEffect(() => {
    if (ensuredRef.current) return;
    ensuredRef.current = true;
    if (sessions.length === 0) createSession();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  const handleNewSession = useCallback(() => {
    // 新建前先中断进行中的请求，避免答案串到别的会话
    controllerRef.current?.abort();
    const session = createSession();
    showToast(`已创建会话：${session.sessionId}`);
  }, [createSession, showToast]);

  const handleDeleteSession = useCallback(
    (sessionId) => {
      const wasActive = sessionId === activeId;
      if (wasActive) controllerRef.current?.abort();
      deleteSession(sessionId);
      showToast(`已删除会话：${sessionId}`);
    },
    [activeId, deleteSession, showToast]
  );

  const handleClear = useCallback(() => {
    if (!activeSession) return;
    clearMessages(activeSession.sessionId);
    showToast('已清空当前会话消息');
  }, [activeSession, clearMessages, showToast]);

  const handleSend = useCallback(
    async (text) => {
      if (sending) return;

      const session = activeSession ?? createSession();
      const sessionId = session.sessionId;

      appendMessage(sessionId, { role: 'user', text, ts: nowTs() });
      appendMessage(sessionId, { role: 'ai', text: '', ts: nowTs() });
      nameSessionFromText(sessionId, text);

      setSending(true);
      setStreamingText('');

      controllerRef.current?.abort();
      const controller = new AbortController();
      controllerRef.current = controller;

      // 后端是非流式接口：模型整段生成完才返回，实测 5~60s，偶尔会被连接重置。
      // 兜一个 90s 客户端超时，避免用户对着"发送中..."无限等待。
      const timedOut = { value: false };
      const timer = setTimeout(() => {
        timedOut.value = true;
        controller.abort();
      }, 90_000);

      let buffer = '';
      try {
        await sendChatMessage({
          userId,
          sessionId,
          prompt: text,
          signal: controller.signal,
          onChunk: (delta) => {
            buffer += delta;
            setStreamingText(buffer);
          },
        });
        setLastAiText(sessionId, buffer || '(空响应)');
      } catch (error) {
        if (error?.name === 'AbortError') {
          setLastAiText(
            sessionId,
            timedOut.value
              ? '请求超时（90s 内后端没有返回）。可能是模型响应慢或到 api.deepseek.com 的连接被重置，请重发一次。'
              : buffer || '(已中断)'
          );
          if (timedOut.value) showToast('请求超时，请重试');
        } else {
          // 流式下可能已经吐出半段内容：保留它，只在末尾标注中断，不要清空
          const reason = error?.message || String(error);
          setLastAiText(
            sessionId,
            buffer
              ? `${buffer}\n\n——（连接中断：${reason}，以上为已收到的部分）`
              : `请求失败：${reason}`
          );
          showToast('请求中断（模型接口不稳定 / 网络抖动），可重发一次');
        }
      } finally {
        clearTimeout(timer);
        setStreamingText(null);
        setSending(false);
        controllerRef.current = null;
      }
    },
    [
      activeSession,
      appendMessage,
      createSession,
      nameSessionFromText,
      sending,
      setLastAiText,
      showToast,
      userId,
    ]
  );

  return (
    <>
      <div className="app">
        <Sidebar
          sessions={sessions}
          activeId={activeId}
          userId={userId}
          theme={theme}
          onToggleTheme={toggleTheme}
          onNewSession={handleNewSession}
          onSelectSession={selectSession}
          onDeleteSession={handleDeleteSession}
        />
        <ChatPanel
          session={activeSession}
          endpoint={CHAT_ENDPOINT}
          streamingText={streamingText}
          sending={sending}
          onSend={handleSend}
          onClear={handleClear}
        />
      </div>
      <Toast message={toast} />
    </>
  );
}
