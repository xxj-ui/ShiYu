import { useCallback, useEffect, useRef, useState } from 'react';

/** 底部一次性提示，2.6s 自动消失（替代旧版的 toast div） */
export function useToast(duration = 2600) {
  const [message, setMessage] = useState('');
  const timerRef = useRef(null);

  const showToast = useCallback(
    (msg) => {
      setMessage(msg);
      if (timerRef.current) clearTimeout(timerRef.current);
      timerRef.current = setTimeout(() => setMessage(''), duration);
    },
    [duration]
  );

  useEffect(() => () => timerRef.current && clearTimeout(timerRef.current), []);

  return { toast: message, showToast };
}
