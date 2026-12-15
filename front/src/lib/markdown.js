/**
 * 轻量 Markdown 渲染：只覆盖客服回答会用到的子集
 * （段落、无序/有序列表、引用、小标题、加粗、行内代码）。
 *
 * 所有文本先转义再拼标签，渲染结果可以安全地交给 React 的 dangerouslySetInnerHTML。
 */

const ESCAPES = { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' };

export function escapeHtml(text) {
  return String(text).replace(/[&<>"']/g, (c) => ESCAPES[c]);
}

/** 行内标记：**加粗** 与 `代码` */
export function inlineToHtml(text) {
  return escapeHtml(text)
    .replace(/`([^`]+)`/g, '<code>$1</code>')
    .replace(/\*\*([^*]+)\*\*/g, '<strong>$1</strong>');
}

/**
 * 把纯文本切成块：
 *   { type: 'p', lines: string[] }
 *   { type: 'ul' | 'ol', items: string[] }
 *   { type: 'quote', text: string }
 *   { type: 'h4', text: string }
 */
export function parseBlocks(text) {
  const lines = String(text).split(/\r?\n/);
  const blocks = [];
  let para = [];
  let list = null;

  const flushPara = () => {
    if (para.length) {
      blocks.push({ type: 'p', lines: para });
      para = [];
    }
  };
  const flushList = () => {
    if (list) {
      blocks.push(list);
      list = null;
    }
  };
  const flushAll = () => {
    flushPara();
    flushList();
  };

  for (const rawLine of lines) {
    const line = rawLine.trimEnd();
    if (!line.trim()) {
      flushAll();
      continue;
    }

    const ul = line.match(/^\s*[-*]\s+(.*)$/);
    const ol = line.match(/^\s*\d+[.、]\s+(.*)$/);
    const quote = line.match(/^\s*>\s?(.*)$/);
    const heading = line.match(/^\s*#{2,4}\s+(.*)$/);

    if (ul) {
      flushPara();
      if (!list || list.type !== 'ul') {
        flushList();
        list = { type: 'ul', items: [] };
      }
      list.items.push(ul[1]);
      continue;
    }
    if (ol) {
      flushPara();
      if (!list || list.type !== 'ol') {
        flushList();
        list = { type: 'ol', items: [] };
      }
      list.items.push(ol[1]);
      continue;
    }
    if (quote) {
      flushAll();
      blocks.push({ type: 'quote', text: quote[1] });
      continue;
    }
    if (heading) {
      flushAll();
      blocks.push({ type: 'h4', text: heading[1] });
      continue;
    }

    flushList();
    para.push(line);
  }

  flushAll();
  return blocks;
}
