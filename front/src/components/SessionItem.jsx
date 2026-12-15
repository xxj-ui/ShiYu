import { shortTime } from '../lib/format.js';
import { TrashIcon } from './icons.jsx';

/** 单条会话：标题 + 时间，hover/focus 时才露出删除按钮 */
export default function SessionItem({ session, active, onSelect, onDelete }) {
  return (
    <div
      className={`session-item${active ? ' active' : ''}`}
      role="button"
      tabIndex={0}
      title={session.title}
      onClick={() => onSelect(session.sessionId)}
      onKeyDown={(e) => {
        if (e.key === 'Enter' || e.key === ' ') {
          e.preventDefault();
          onSelect(session.sessionId);
        }
      }}
    >
      <span className="session-title">{session.title}</span>
      <span className="session-time">{shortTime(session.createdAt)}</span>
      <button
        type="button"
        className="session-del"
        title="删除会话"
        aria-label={`删除会话 ${session.title}`}
        onClick={(e) => {
          e.stopPropagation();
          onDelete(session.sessionId);
        }}
      >
        <TrashIcon />
      </button>
    </div>
  );
}
