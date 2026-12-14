import SessionItem from './SessionItem.jsx';

/**
 * 左侧栏：品牌、主题切换、新建会话、会话列表、userId。
 * 纯展示组件，所有动作通过 props 回传给 App。
 */
export default function Sidebar({
  sessions,
  activeId,
  userId,
  theme,
  onToggleTheme,
  onNewSession,
  onSelectSession,
  onDeleteSession,
}) {
  const sorted = sessions.slice().sort((a, b) => b.createdAt - a.createdAt);

  return (
    <aside className="sidebar">
      <div className="sidebar-header">
        <div className="brand" title="拾语·智能客服">
          <span className="dot" />
          <span>拾语</span>
        </div>
        <div className="sidebar-actions">
          <button
            type="button"
            className="btn icon"
            title={theme === 'light' ? '切换到黑夜' : '切换到白天'}
            onClick={onToggleTheme}
          >
            {theme === 'light' ? '☀️' : '🌙'}
          </button>
          <button type="button" className="btn primary" title="新建会话" onClick={onNewSession}>
            + 新建
          </button>
        </div>
      </div>

      <div className="sessions">
        {sorted.map((session) => (
          <SessionItem
            key={session.sessionId}
            session={session}
            active={session.sessionId === activeId}
            onSelect={onSelectSession}
            onDelete={onDeleteSession}
          />
        ))}

        {sorted.length === 0 && (
          <div className="empty-hint">
            还没有会话，点击上方 <b>新建</b> 开始。
          </div>
        )}
      </div>

      <div className="sidebar-footer">
        userId：<span className="pill">{userId ?? '-'}</span>
      </div>
    </aside>
  );
}
