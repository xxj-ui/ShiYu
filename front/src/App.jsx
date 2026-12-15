import { useCallback, useEffect, useRef, useState } from 'react';
import Sidebar from './components/Sidebar.jsx';
import ChatPanel from './components/ChatPanel.jsx';
import Toast from './components/Toast.jsx';
import { ConfirmDialog, InfoDialog } from './components/Dialogs.jsx';
import { useSessions } from './hooks/useSessions.js';
import { useTheme } from './hooks/useTheme.js';
import { useToast } from './hooks/useToast.js';
import { sendChatMessage } from './api/chatClient.js';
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
  const [drawerOpen, setDrawerOpen] = useState(false);
  const [dialog, setDialog] = useState(null);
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

  const closeDialog = useCallback(() => setDialog(null), []);

  // 移动端抽屉：Esc 关闭
  useEffect(() => {
    if (!drawerOpen) return undefined;
    const onKey = (e) => {
      if (e.key === 'Escape') setDrawerOpen(false);
    };
    document.addEventListener('keydown', onKey);
    return () => document.removeEventListener('keydown', onKey);
  }, [drawerOpen]);

  /** 停止生成：保留已收到的半段内容，由 catch 分支收尾 */
  const handleStop = useCallback(() => {
    controllerRef.current?.abort();
  }, []);

  const handleNewSession = useCallback(() => {
    // 新建前先中断进行中的请求，避免答案串到别的会话
    controllerRef.current?.abort();
    createSession();
    setDrawerOpen(false);
  }, [createSession]);

  const handleSelectSession = useCallback(
    (sessionId) => {
      if (sessionId !== activeId) {
        controllerRef.current?.abort();
        selectSession(sessionId);
      }
      setDrawerOpen(false);
    },
    [activeId, selectSession]
  );

  const handleDeleteSession = useCallback(
    (sessionId) => {
      const target = sessions.find((s) => s.sessionId === sessionId);
      if (!target) return;
      setDialog({
        type: 'confirm',
        title: '删除会话？',
        body: `「${target.title}」及其中的 ${target.messages.length} 条消息会被删除，操作不可撤销。`,
        confirmText: '删除',
        danger: true,
        onConfirm: () => {
          if (sessionId === activeId) controllerRef.current?.abort();
          deleteSession(sessionId);
          showToast('已删除会话');
        },
      });
    },
    [sessions, activeId, deleteSession, showToast]
  );

  const handleClear = useCallback(() => {
    if (!activeSession) return;
    const { sessionId, title, messages } = activeSession;
    if (messages.length === 0) {
      showToast('当前会话没有消息');
      return;
    }
    setDialog({
      type: 'confirm',
      title: '清空当前会话？',
      body: `将删除「${title}」中的 ${messages.length} 条消息，操作不可撤销。`,
      confirmText: '清空',
      danger: true,
      onConfirm: () => {
        controllerRef.current?.abort();
        clearMessages(sessionId);
        showToast('已清空当前会话消息');
      },
    });
  }, [activeSession, clearMessages, showToast]);

  const handleSend = useCallback(
    async (text) => {
      if (sending) {
        showToast('正在生成回答，请稍候或点击停止');
        return;
      }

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

      // 兜一个 90s 客户端超时，避免用户对着「正在检索」无限等待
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
              : buffer || '（已停止生成）'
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

  const openInfo = useCallback(() => setDialog({ type: 'info' }), []);

  return (
    <>
      <div className="app">
        <div
          className={`scrim${drawerOpen ? ' show' : ''}`}
          onClick={() => setDrawerOpen(false)}
        />
        <Sidebar
          sessions={sessions}
          activeId={activeId}
          userId={userId}
          theme={theme}
          drawerOpen={drawerOpen}
          onToggleTheme={toggleTheme}
          onNewSession={handleNewSession}
          onSelectSession={handleSelectSession}
          onDeleteSession={handleDeleteSession}
          onOpenInfo={openInfo}
        />
        <ChatPanel
          session={activeSession}
          streamingText={streamingText}
          sending={sending}
          onSend={handleSend}
          onStop={handleStop}
          onClear={handleClear}
          onOpenInfo={openInfo}
          onOpenDrawer={() => setDrawerOpen(true)}
          onBusy={() => showToast('正在生成回答，请稍候或点击停止')}
        />
      </div>
      <Toast message={toast} />
      {dialog?.type === 'confirm' && (
        <ConfirmDialog
          title={dialog.title}
          body={dialog.body}
          confirmText={dialog.confirmText}
          danger={dialog.danger}
          onCancel={closeDialog}
          onConfirm={() => {
            const run = dialog.onConfirm;
            setDialog(null);
            if (run) run();
          }}
        />
      )}
      {dialog?.type === 'info' && (
        <InfoDialog session={activeSession} userId={userId} onClose={closeDialog} />
      )}
    </>
  );
}
