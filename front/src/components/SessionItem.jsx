import { previewOf } from '../lib/format.js';

export default function SessionItem({ session, active, onSelect, onDelete }) {
  return (
    <div
      className={`session-item${active ? ' active' : ''}`}
      onClick={() => onSelect(session.sessionId)}
      role="button"
      tabIndex={0}
      onKeyDown={(e) => {
        if (e.key === 'Enter' || e.key === ' ') onSelect(session.sessionId);
      }}
    >
      <div className="session-title">
        <div className="session-title-left">
          <span className="session-title-text" title={session.title}>
            {session.title}
          </span>
          <span className="pill" title="sessionId">
            {session.sessionId}
          </span>
        </div>
        <div className="session-actions">
          <button
            type="button"
            className="btn small danger"
            title="删除会话"
            onClick={(e) => {
              e.stopPropagation();
              onDelete(session.sessionId);
            }}
          >
            删
          </button>
        </div>
      </div>
      <div className="session-meta">
        {previewOf(session.messages)}
        <br />
        创建：{new Date(session.createdAt).toLocaleString()}
      </div>
    </div>
  );
}
