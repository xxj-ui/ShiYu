import SessionItem from './SessionItem.jsx';
import { InfoIcon, MoonIcon, PlusIcon, SunIcon } from './icons.jsx';
import { dayLabel } from '../lib/format.js';

const GROUPS = ['今天', '昨天', '更早'];

/**
 * 左侧栏：品牌、主题切换、新建对话、按日期分组的会话列表、用户入口（会话信息）。
 * 纯展示组件，所有动作通过 props 回传给 App。
 */
export default function Sidebar({
  sessions,
  activeId,
  userId,
  theme,
  drawerOpen,
  onToggleTheme,
  onNewSession,
  onSelectSession,
  onDeleteSession,
  onOpenInfo,
}) {
  const sorted = sessions.slice().sort((a, b) => b.createdAt - a.createdAt);
  const groups = { 今天: [], 昨天: [], 更早: [] };
  for (const s of sorted) groups[dayLabel(s.createdAt)].push(s);

  const themeLabel = theme === 'dark' ? '切换到浅色主题' : '切换到深色主题';

  return (
    <aside className={`sidebar${drawerOpen ? ' open' : ''}`} aria-label="会话列表">
      <div className="sidebar-head">
        <div className="brand">
          <span className="brand-seal" aria-hidden="true">
            拾
          </span>
          <div className="brand-text">
            <div className="brand-name">拾语</div>
            <div className="brand-sub">产品 · 政策 · 售后答疑</div>
          </div>
        </div>
        <button
          type="button"
          className="icon-btn"
          title={themeLabel}
          aria-label={themeLabel}
          onClick={onToggleTheme}
        >
          {theme === 'dark' ? <SunIcon /> : <MoonIcon />}
        </button>
      </div>

      <button type="button" className="new-chat" onClick={onNewSession}>
        <PlusIcon />
        新建对话
      </button>

      <nav className="sessions" aria-label="历史会话">
        {sorted.length === 0 && (
          <div className="empty-sessions">还没有会话，点击上方「新建对话」开始。</div>
        )}
        {GROUPS.map(
          (label) =>
            groups[label].length > 0 && (
              <div key={label}>
                <div className="group-label">{label}</div>
                {groups[label].map((session) => (
                  <SessionItem
                    key={session.sessionId}
                    session={session}
                    active={session.sessionId === activeId}
                    onSelect={onSelectSession}
                    onDelete={onDeleteSession}
                  />
                ))}
              </div>
            )
        )}
      </nav>

      <div className="sidebar-foot">
        <button type="button" className="user-chip" title="查看会话信息" onClick={onOpenInfo}>
          <span>
            用户 <span className="mono">{userId}</span>
          </span>
          <InfoIcon />
        </button>
      </div>
    </aside>
  );
}
