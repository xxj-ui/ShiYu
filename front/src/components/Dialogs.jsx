import { useEffect, useRef } from 'react';
import { STREAM_ENDPOINT } from '../api/chatClient.js';

/** 基础弹层：Escape / 点击遮罩关闭，打开期间锁住焦点到弹层按钮上 */
function Modal({ label, children, onClose }) {
  useEffect(() => {
    const onKey = (e) => {
      if (e.key === 'Escape') onClose();
    };
    document.addEventListener('keydown', onKey);
    return () => document.removeEventListener('keydown', onKey);
  }, [onClose]);

  return (
    <div
      className="modal-backdrop"
      onMouseDown={(e) => {
        if (e.target === e.currentTarget) onClose();
      }}
    >
      <div className="modal" role="dialog" aria-modal="true" aria-label={label}>
        {children}
      </div>
    </div>
  );
}

/** 危险操作确认框：danger 时默认把焦点放在「取消」上，避免回车误触 */
export function ConfirmDialog({
  title,
  body,
  confirmText = '确认',
  danger = false,
  onCancel,
  onConfirm,
}) {
  const cancelRef = useRef(null);
  const confirmRef = useRef(null);

  useEffect(() => {
    (danger ? cancelRef.current : confirmRef.current)?.focus();
  }, [danger]);

  return (
    <Modal label={title} onClose={onCancel}>
      <h3>{title}</h3>
      <p>{body}</p>
      <div className="modal-actions">
        <button type="button" className="btn" ref={cancelRef} onClick={onCancel}>
          取消
        </button>
        <button
          type="button"
          className={`btn ${danger ? 'danger' : 'primary'}`}
          ref={confirmRef}
          onClick={onConfirm}
        >
          {confirmText}
        </button>
      </div>
    </Modal>
  );
}

/** 会话信息：把 sessionId / userId / 接口从主界面收进这里，排障时再看 */
export function InfoDialog({ session, userId, onClose }) {
  const closeRef = useRef(null);

  useEffect(() => {
    closeRef.current?.focus();
  }, []);

  return (
    <Modal label="会话信息" onClose={onClose}>
      <h3>会话信息</h3>
      <dl className="info-list">
        <dt>当前会话</dt>
        <dd>{session ? session.title : '未选择'}</dd>
        <dt>sessionId</dt>
        <dd className="mono">{session ? session.sessionId : '-'}</dd>
        <dt>userId</dt>
        <dd className="mono">{userId}</dd>
        <dt>接口</dt>
        <dd className="mono">POST {STREAM_ENDPOINT}</dd>
      </dl>
      <p className="modal-note">
        userId / sessionId 由主系统在调用时传入，本模块不做登录与身份校验。回答基于知识库检索与工具返回；金额争议、责任判定等事项会引导至人工渠道。
      </p>
      <div className="modal-actions">
        <button type="button" className="btn primary" ref={closeRef} onClick={onClose}>
          知道了
        </button>
      </div>
    </Modal>
  );
}
