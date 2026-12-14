import { useCallback, useEffect, useMemo, useState } from 'react';
import { gen6, nowTs, titleFromText } from '../lib/format.js';

const STORAGE_KEY = 'sessions';

function readFromStorage() {
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    if (!raw) return [];
    const arr = JSON.parse(raw);
    return Array.isArray(arr) ? arr : [];
  } catch {
    return [];
  }
}

/**
 * 会话状态的唯一来源：
 * - 列表 + 消息全部存 localStorage（与旧版 gpt.html 同 key，方便平滑迁移）
 * - 真正的对话记忆在后端 Redis，这里只负责界面上的历史
 */
export function useSessions() {
  const [sessions, setSessions] = useState(readFromStorage);
  const [activeId, setActiveId] = useState(() => readFromStorage()[0]?.sessionId ?? null);

  useEffect(() => {
    try {
      localStorage.setItem(STORAGE_KEY, JSON.stringify(sessions));
    } catch {
      /* 隐私模式写不进去就忽略，界面照常可用 */
    }
  }, [sessions]);

  const activeSession = useMemo(
    () => sessions.find((s) => s.sessionId === activeId) ?? null,
    [sessions, activeId]
  );

  const createSession = useCallback(() => {
    const sessionId = gen6();
    const session = {
      sessionId,
      title: `新会话 ${sessionId}`,
      createdAt: nowTs(),
      messages: [],
    };
    setSessions((prev) => [session, ...prev]);
    setActiveId(sessionId);
    return session;
  }, []);

  const selectSession = useCallback((sessionId) => setActiveId(sessionId), []);

  const deleteSession = useCallback(
    (sessionId) => {
      setSessions((prev) => {
        const next = prev.filter((s) => s.sessionId !== sessionId);
        setActiveId((currentActive) => {
          if (currentActive !== sessionId) return currentActive;
          return next[0]?.sessionId ?? null;
        });
        return next;
      });
    },
    []
  );

  const clearMessages = useCallback((sessionId) => {
    setSessions((prev) =>
      prev.map((s) => (s.sessionId === sessionId ? { ...s, messages: [] } : s))
    );
  }, []);

  const appendMessage = useCallback((sessionId, message) => {
    setSessions((prev) =>
      prev.map((s) =>
        s.sessionId === sessionId ? { ...s, messages: [...s.messages, message] } : s
      )
    );
  }, []);

  /** 流式过程中把最后一条 AI 消息的文本替换掉 */
  const setLastAiText = useCallback((sessionId, text) => {
    setSessions((prev) =>
      prev.map((s) => {
        if (s.sessionId !== sessionId) return s;
        const messages = s.messages.slice();
        for (let i = messages.length - 1; i >= 0; i -= 1) {
          if (messages[i].role === 'ai') {
            messages[i] = { ...messages[i], text };
            break;
          }
        }
        return { ...s, messages };
      })
    );
  }, []);

  /** 首条用户消息决定会话标题 */
  const nameSessionFromText = useCallback((sessionId, text) => {
    setSessions((prev) =>
      prev.map((s) => {
        if (s.sessionId !== sessionId) return s;
        const userCount = s.messages.filter((m) => m.role === 'user').length;
        if (userCount !== 1) return s;
        return { ...s, title: titleFromText(text) };
      })
    );
  }, []);

  return {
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
  };
}
