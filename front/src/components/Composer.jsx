import { useLayoutEffect, useRef, useState } from 'react';
import { SendIcon, StopIcon } from './icons.jsx';

/**
 * 输入区：Enter 发送、Shift+Enter 换行、随内容自动长高。
 * 发送中仍可继续打字，按钮变成「停止生成」；实际发送/中断逻辑在 App 里。
 */
export default function Composer({ sending, onSend, onStop, onBusy }) {
  const [value, setValue] = useState('');
  const inputRef = useRef(null);

  // 高度自适应：内容变化时重算
  useLayoutEffect(() => {
    const el = inputRef.current;
    if (!el) return;
    el.style.height = 'auto';
    el.style.height = `${Math.min(el.scrollHeight, 160)}px`;
  }, [value]);

  const submit = () => {
    const text = value.trim();
    if (!text) return;
    if (sending) {
      onBusy?.();
      return;
    }
    onSend(text);
    setValue('');
  };

  return (
    <footer className="composer">
      <div className="composer-inner">
        <div className="composer-box">
          <textarea
            ref={inputRef}
            rows={1}
            value={value}
            placeholder="输入你的问题…"
            aria-label="输入你的问题"
            onChange={(e) => setValue(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === 'Enter' && !e.shiftKey && !e.nativeEvent.isComposing) {
                e.preventDefault();
                submit();
              }
            }}
          />
          <button
            type="button"
            className={`send-btn${sending ? ' stop' : ''}`}
            disabled={!sending && value.trim().length === 0}
            title={sending ? '停止生成' : '发送'}
            aria-label={sending ? '停止生成' : '发送'}
            onClick={sending ? onStop : submit}
          >
            {sending ? <StopIcon /> : <SendIcon />}
          </button>
        </div>
        <div className="composer-hint">
          <span className="trust">回答基于知识库检索；金额与责任事项请以人工客服核实为准</span>
          <span>Enter 发送 · Shift+Enter 换行</span>
        </div>
      </div>
    </footer>
  );
}
