import { fmtTime } from '../lib/format.js';
import { inlineToHtml, parseBlocks } from '../lib/markdown.js';
import Thinking from './Thinking.jsx';

const CARET = '<span class="caret"></span>';

function renderBlock(block, key, withCaret) {
  const caret = withCaret ? CARET : '';

  if (block.type === 'p') {
    const html = block.lines.map(inlineToHtml).join('<br>') + caret;
    return <p key={key} dangerouslySetInnerHTML={{ __html: html }} />;
  }

  if (block.type === 'ul' || block.type === 'ol') {
    const Tag = block.type;
    return (
      <Tag key={key}>
        {block.items.map((item, i) => {
          const html = inlineToHtml(item) + (withCaret && i === block.items.length - 1 ? caret : '');
          return <li key={i} dangerouslySetInnerHTML={{ __html: html }} />;
        })}
      </Tag>
    );
  }

  if (block.type === 'quote') {
    return (
      <blockquote key={key} dangerouslySetInnerHTML={{ __html: inlineToHtml(block.text) + caret }} />
    );
  }

  return <h4 key={key} dangerouslySetInnerHTML={{ __html: inlineToHtml(block.text) + caret }} />;
}

/**
 * 一条消息：
 * - 用户消息：右对齐墨色气泡
 * - AI 消息：左对齐正文（无气泡），支持轻量 Markdown；streaming 时末尾带光标，
 *   首字节到达前显示等待计时
 */
export default function MessageRow({ message, streaming = false }) {
  if (message.role === 'user') {
    return (
      <div className="msg user">
        <div className="user-bubble">{message.text}</div>
        <div className="msg-time">{fmtTime(message.ts)}</div>
      </div>
    );
  }

  const waiting = streaming && !message.text;
  const blocks = waiting ? [] : parseBlocks(message.text || '');

  return (
    <article className="msg ai">
      <div className="msg-head">
        <span className="msg-author">拾语</span>
        <span className="msg-time">{fmtTime(message.ts)}</span>
      </div>
      <div className="msg-body">
        {waiting
          ? <Thinking />
          : blocks.map((block, i) => renderBlock(block, i, streaming && i === blocks.length - 1))}
      </div>
    </article>
  );
}
