import { useLayoutEffect, useRef } from 'react';

/**
 * 输入区：Enter 发送、Shift+Enter 换行、随内容自动长高。
 * 发送逻辑本身在 App 里，这里只负责输入体验。
 */
export default function Composer({ sending, onSend }) {
  const inputRef = useRef(null);
  const textRef = useRef('');

  // 高度自适应：input / 内容变化时重算
  const resize = () => {
    const el = inputRef.current;
    if (!el) return;
    el.style.height = 'auto';
    el.style.height = `${Math.min(el.scrollHeight, 160)}px`;
  };

  useLayoutEffect(() => {
    resize();
  }, [sending]);

  const handleSend = () => {
    const value = textRef.current.trim();
    if (!value) return;
    onSend(value);
    textRef.current = '';
    if (inputRef.current) inputRef.current.value = '';
    resize();
  };

  return (
    <div className="composer">
      <textarea
        ref={inputRef}
        placeholder="输入内容，Enter 发送，Shift+Enter 换行..."
        disabled={sending}
        onChange={(e) => {
          textRef.current = e.target.value;
          resize();
        }}
        onKeyDown={(e) => {
          if (e.key === 'Enter' && !e.shiftKey) {
            e.preventDefault();
            handleSend();
          }
        }}
      />
      <button type="button" className="btn primary" disabled={sending} onClick={handleSend}>
        {sending ? '发送中...' : '发送'}
      </button>
    </div>
  );
}
