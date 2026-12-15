import { useEffect, useState } from 'react';

/**
 * 等待首个字节时的占位提示：明确文案 + 计时，避免用户对着空白气泡干等。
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
