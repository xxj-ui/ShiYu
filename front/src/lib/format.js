/** 时间戳（毫秒） */
export function nowTs() {
  return Date.now();
}

/** 06:09:31 */
export function fmtTime(ts) {
  const d = new Date(ts);
  const pad = (n) => String(n).padStart(2, '0');
  return `${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
}

/** 随机 6 位数字，用作 userId / sessionId（与原版 gpt.html 一致） */
export function gen6() {
  return Math.floor(100000 + Math.random() * 900000);
}

/** 会话标题：首条消息截断 */
export function titleFromText(text, max = 14) {
  return text.length > max ? `${text.slice(0, max)}…` : text;
}

/** 会话预览：最后一条消息截断 */
export function previewOf(messages, max = 32) {
  const last = messages[messages.length - 1];
  if (!last || !last.text) return '暂无消息，开始聊天吧';
  return last.text.slice(0, max);
}
