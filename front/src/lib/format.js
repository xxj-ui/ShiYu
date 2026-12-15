/** 时间戳（毫秒） */
export function nowTs() {
  return Date.now();
}

/** HH:MM（消息与侧栏展示用，秒级不展示） */
export function fmtTime(ts) {
  const d = new Date(ts);
  const pad = (n) => String(n).padStart(2, '0');
  return `${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

/** 随机 6 位数字，用作 userId / sessionId（与原版 gpt.html 一致） */
export function gen6() {
  return Math.floor(100000 + Math.random() * 900000);
}

/** 会话标题：首条消息截断 */
export function titleFromText(text, max = 14) {
  return text.length > max ? `${text.slice(0, max)}…` : text;
}

/** 当天零点时间戳 */
function startOfDay(ts) {
  const d = new Date(ts);
  d.setHours(0, 0, 0, 0);
  return d.getTime();
}

/** 会话列表分组：今天 / 昨天 / 更早 */
export function dayLabel(ts) {
  const diff = Math.round((startOfDay(Date.now()) - startOfDay(ts)) / 86400000);
  if (diff <= 0) return '今天';
  if (diff === 1) return '昨天';
  return '更早';
}

/** 侧栏时间：今天/昨天显示 HH:MM，更早显示 M/D */
export function shortTime(ts) {
  if (dayLabel(ts) === '更早') {
    const d = new Date(ts);
    return `${d.getMonth() + 1}/${d.getDate()}`;
  }
  return fmtTime(ts);
}
