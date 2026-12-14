/**
 * 与后端的唯一契约都在这个文件里。
 *
 * 默认走同源相对路径 /api/chat：
 *   - 开发期由 vite.config.js 的 proxy 转发到 http://127.0.0.1:10010
 *   - 生产期把 dist 交给 Spring Boot 托管时天然同源
 * 如果前端独立部署在别的域名，构建时给 VITE_API_BASE 赋后端地址即可：
 *   VITE_API_BASE=http://localhost:10010 npm run build
 */
const RAW_BASE = import.meta.env.VITE_API_BASE ?? '';
export const API_BASE = RAW_BASE.replace(/\/$/, '');

/** 流式接口：AiChatController#streamChat，SSE（text/event-stream），逐 token 推送 */
export const STREAM_ENDPOINT = `${API_BASE}/api/streamChat`;
/** 非流式接口：AiChatController#chat，整段生成完一次性返回纯文本 */
export const PLAIN_ENDPOINT = `${API_BASE}/api/chat`;

/** 当前启用哪个由这一行决定：换成 PLAIN_ENDPOINT 就退回非流式 */
export const CHAT_ENDPOINT = STREAM_ENDPOINT;

/**
 * 增量 SSE 解析器。
 *
 * 为什么不能像早期版本那样按行 split：TCP 可能把一个 SSE 帧拆成两段送达
 * （例如 "data:你" 和 "好\n\n"），按行 split 会把半截 "ata:你好" 丢掉 → 少量丢字。
 * 这里按 "\n\n" 帧边界缓冲，只交付完整帧里的 data 内容。
 */
export function createSseParser() {
  let buffer = '';

  return {
    /** 喂入一段原始 chunk，返回本次可交付的文本（可能为空串） */
    push(chunk) {
      buffer += chunk.replace(/\r\n/g, '\n').replace(/\r/g, '\n');

      // 兼容非 SSE 响应：内容不像 SSE 帧，就把原文透传出去
      const looksLikeSse = buffer.includes('data:') || buffer.startsWith('event:');
      if (!looksLikeSse) {
        if (buffer.length < 6) return '';
        const out = buffer;
        buffer = '';
        return out;
      }

      let out = '';
      let boundary = buffer.indexOf('\n\n');
      while (boundary !== -1) {
        const frame = buffer.slice(0, boundary);
        buffer = buffer.slice(boundary + 2);

        const dataLines = frame
          .split('\n')
          .filter((line) => line.startsWith('data:'))
          .map((line) => line.slice(5).replace(/^ /, ''));

        if (dataLines.length) out += dataLines.join('\n');
        boundary = buffer.indexOf('\n\n');
      }
      return out;
    },

    /** 流结束：把残留的不完整帧也吐出来，避免最后一段丢失 */
    flush() {
      const rest = buffer;
      buffer = '';
      if (!rest.includes('data:')) return rest;
      return rest
        .split('\n')
        .filter((line) => line.startsWith('data:'))
        .map((line) => line.slice(5).replace(/^ /, ''))
        .join('\n');
    },
  };
}

/**
 * 发一条消息，边收边把增量文本通过 onChunk 抛出去。
 * @param {{userId:number, sessionId:number, prompt:string, signal?:AbortSignal, onChunk:(delta:string)=>void}} params
 */
export async function sendChatMessage({ userId, sessionId, prompt, signal, onChunk }) {
  const resp = await fetch(CHAT_ENDPOINT, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', Accept: 'text/event-stream' },
    body: JSON.stringify({ userId, sessionId, prompt }),
    signal,
  });

  if (!resp.ok) {
    const detail = await resp.text().catch(() => '');
    throw new Error(`HTTP ${resp.status} ${resp.statusText} ${detail}`.trim());
  }

  const contentType = resp.headers.get('content-type') || '';
  const isSse = contentType.includes('text/event-stream');
  const parser = createSseParser();

  // 某些环境没有 ReadableStream（老浏览器 / 被 polyfill 掉），退化成一次性读取
  if (!resp.body?.getReader) {
    const text = await resp.text();
    onChunk(isSse ? parser.push(text) + parser.flush() : text);
    return;
  }

  const reader = resp.body.getReader();
  const decoder = new TextDecoder('utf-8');
  for (;;) {
    const { value, done } = await reader.read();
    if (done) break;
    if (!value) continue;
    const chunk = decoder.decode(value, { stream: true });
    onChunk(isSse ? parser.push(chunk) : chunk);
  }
  const tail = decoder.decode();
  if (tail) onChunk(isSse ? parser.push(tail) : tail);
  if (isSse) onChunk(parser.flush());
}
