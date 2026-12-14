import { useEffect, useState } from 'react';

/**
 * 等待首个字节时的占位提示。
 * 后端要等模型整段生成完才返回（/api/chat 非流式），期间前端只有空白气泡，
 * 很容易误以为"根本没调接口"，所以这里给出计时器 + 明确文案。
 */
export default function Thinking() {
  const [seconds, setSeconds] = useState(0);

  useEffect(() => {
    const timer = setInterval(() => setSeconds((s) => s + 1), 1000);
    return () => clearInterval(timer);
  }, []);

  return (
    <span className="thinking">
      正在检索知识库并生成回答
      <span className="dots">
        <i />
        <i />
        <i />
      </span>
      <span className="elapsed">{seconds}s</span>
    </span>
  );
}
