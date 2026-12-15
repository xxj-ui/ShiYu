/**
 * 拾语 · 智能客服 —— 交互原型脚本
 *
 * 纯静态演示：会话存在 localStorage，回答由本地 mock 生成并模拟流式输出，
 * 不请求后端。交互范围：新建/切换/删除会话、发送与停止生成、清空、
 * 主题切换、会话信息弹层、移动端抽屉、滚动跟随。
 */
(() => {
  'use strict';

  const STORAGE_KEY = 'shiyu-proto-v1';
  const THEME_KEY = 'shiyu-proto-theme';
  const USER_ID = 835192;
  const STICK_THRESHOLD = 48;

  const el = {
    sidebar: document.getElementById('sidebar'),
    scrim: document.getElementById('scrim'),
    sessions: document.getElementById('sessions'),
    newChatBtn: document.getElementById('newChatBtn'),
    themeBtn: document.getElementById('themeBtn'),
    infoBtn: document.getElementById('infoBtn'),
    drawerBtn: document.getElementById('drawerBtn'),
    topTitle: document.getElementById('topTitle'),
    menuBtn: document.getElementById('menuBtn'),
    menu: document.getElementById('menu'),
    chat: document.getElementById('chat'),
    jumpLatest: document.getElementById('jumpLatest'),
    input: document.getElementById('input'),
    sendBtn: document.getElementById('sendBtn'),
    modalBackdrop: document.getElementById('modalBackdrop'),
    modal: document.getElementById('modal'),
    toast: document.getElementById('toast'),
  };

  let state = { sessions: [], activeId: null };
  let generating = null; // { sessionId, aiMsg, startedAt, thinkTimer, chunkTimer, elapsedTimer }
  let stick = true;
  let rafId = 0;
  let toastTimer = 0;

  /* ---------------- 基础工具 ---------------- */

  const pad2 = (n) => String(n).padStart(2, '0');

  function startOfDay(ts) {
    const d = new Date(ts);
    d.setHours(0, 0, 0, 0);
    return d.getTime();
  }

  function dayLabel(ts) {
    const diff = Math.round((startOfDay(Date.now()) - startOfDay(ts)) / 86400000);
    if (diff <= 0) return '今天';
    if (diff === 1) return '昨天';
    return '更早';
  }

  function fmtTime(ts) {
    const d = new Date(ts);
    return `${pad2(d.getHours())}:${pad2(d.getMinutes())}`;
  }

  function shortTime(ts) {
    if (dayLabel(ts) === '更早') {
      const d = new Date(ts);
      return `${d.getMonth() + 1}/${d.getDate()}`;
    }
    return fmtTime(ts);
  }

  function truncateTitle(text) {
    const clean = String(text).replace(/\s+/g, ' ').trim();
    return clean.length > 18 ? `${clean.slice(0, 18)}…` : clean;
  }

  function toast(message) {
    el.toast.textContent = message;
    el.toast.classList.add('show');
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => el.toast.classList.remove('show'), 2000);
  }

  function save() {
    try {
      localStorage.setItem(STORAGE_KEY, JSON.stringify(state));
    } catch {
      /* 隐私模式下写不进去也不影响演示 */
    }
  }

  function loadStore() {
    try {
      const raw = localStorage.getItem(STORAGE_KEY);
      if (!raw) return null;
      const parsed = JSON.parse(raw);
      if (!parsed || !Array.isArray(parsed.sessions)) return null;
      return parsed;
    } catch {
      return null;
    }
  }

  /* ---------------- 轻量 Markdown 渲染 ---------------- */

  const ESCAPES = { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' };
  const escapeHtml = (s) => String(s).replace(/[&<>"']/g, (c) => ESCAPES[c]);

  function inlineMd(text) {
    return escapeHtml(text)
      .replace(/`([^`]+)`/g, '<code>$1</code>')
      .replace(/\*\*([^*]+)\*\*/g, '<strong>$1</strong>');
  }

  /** 只支持段落、无序/有序列表、引用、小标题、加粗、行内代码——够客服回答用 */
  function renderMarkdown(text) {
    const lines = String(text).split(/\r?\n/);
    const out = [];
    let para = [];
    let list = null;

    const flushPara = () => {
      if (para.length) {
        out.push(`<p>${para.map(inlineMd).join('<br>')}</p>`);
        para = [];
      }
    };
    const flushList = () => {
      if (list) {
        out.push(`<${list.type}>${list.items.map((i) => `<li>${inlineMd(i)}</li>`).join('')}</${list.type}>`);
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
        out.push(`<blockquote>${inlineMd(quote[1])}</blockquote>`);
        continue;
      }
      if (heading) {
        flushAll();
        out.push(`<h4>${inlineMd(heading[1])}</h4>`);
        continue;
      }
      flushList();
      para.push(line);
    }
    flushAll();
    return out.join('');
  }

  /* ---------------- 本地模拟知识库回答（口径对齐 docs-kb） ---------------- */

  const KB = [
    {
      match: /人工|转接|客服电话|热线/,
      reply: `如需人工客服，可以通过以下方式联系：

- **在线客服**：App 或小程序内「我的 → 在线客服」，服务时间每天 9:00–21:00
- **客服热线**：400-800-1234，工作日 9:00–18:00，拨打前建议准备好订单号

退款、换货、维修、物流查询一般可以在订单页自助完成；金额争议、发票问题、价保申请需要人工核实。我这边无法在对话里直接为你转接人工。`,
    },
    {
      match: /发票|开票|抬头|税号/,
      reply: `发票规则如下：

1. **电子发票**：订单完成后 24 小时内自动开具，可在订单详情「发票」入口下载；
2. **纸质发票**：需在下单时勾选，随包裹寄出，发货后不支持补开；
3. **抬头与税号**：单位抬头需在下单时填写，开票后不支持修改；
4. **退换货后**：发生退款时电子发票由系统自动红冲，纸质发票需随退货寄回。`,
    },
    {
      match: /运费|谁承担|谁出|拒收/,
      reply: `退货运费按原因区分：

- **质量问题、错发漏发**：运费由平台承担，先垫付，寄回后凭运单号与运费凭证报销；
- **七天无理由退货**：运费由用户承担，平台在退款时扣除 **10 元** 基础运费；若下单时购买了运费险，由保险公司按保单赔付；
- **无理由拒收**：往返运费由用户承担。

我这边不能直接为你受理退货，需要你在「我的订单 → 申请售后」里提交。`,
    },
    {
      match: /(退款|退钱).*(到账|多久|时间)|到账|多久.*能退/,
      reply: `退款时间取决于审核与支付渠道：

1. 退货申请提交后 **1–3 个工作日** 完成审核；
2. 审核通过后原路退回：微信 / 支付宝一般 1–3 个工作日，银行卡 3–7 个工作日，余额即时到账；
3. 到账时间由支付渠道决定，以银行或支付平台为准，我这边不做具体天数承诺。

超过上述时限仍未到账，请准备订单号与支付流水号联系人工客服核实。`,
    },
    {
      match: /七天|无理由|能退吗|可以退吗|退货|退换/,
      reply: `七天无理由退货的条件：

- 自 **签收当天** 起 7 天内申请，商品未使用、吊牌与包装完整、不影响二次销售；
- 生鲜、定制类、已拆封的个人护理用品（如电动牙刷头）、已激活的电子产品等不适用；
- 申请通过后 7 天内需要寄出，超时申请自动关闭；
- 寄回需包含全部配件、赠品与包装，验收有使用痕迹或缺少配件可能拒收或扣费。

提交入口在「我的订单 → 申请售后」，无法自助提交时可以联系人工客服。`,
    },
    {
      match: /配送|时效|几天到|多久能到|发货|偏远|快递/,
      reply: `配送范围与时效：

1. 全国大陆地区配送；新疆、西藏、内蒙古部分偏远地区可能无法配送或需额外运费，下单时页面会提示；港澳台及海外暂不支持；
2. 现货商品付款后 **48 小时内** 发出，大促期间可能延迟至 72 小时；
3. 一般地区发货后 2–4 天到货，偏远地区 5–7 天；
4. 默认顺丰、中通、韵达，不可指定快递公司。

具体包裹走到哪一步，可以把订单号发我，我帮你查物流。`,
    },
    {
      match: /漏水|坏了|故障|维修|保修|质量|售后|工单|能修/,
      reply: `这种情况可以登记售后工单，我已经为你提交：

- **工单号**：GD20261215001（由系统生成）
- **类型**：质量问题 · 维修申请
- **当前状态**：待审核
- **下一步**：审核结果 1–3 个工作日通过 App 消息通知；审核通过后按页面提示寄回，寄修往返运费由平台承担

保修期为签收之日起 12 个月，人为损坏、私自拆修不在免费保修范围。处理时长以审核结果为准，这里不做承诺。`,
    },
    {
      match: /订单|物流|到哪|单号|查件/,
      reply: `查到这笔订单的最新状态：

- **订单号**：SY20261213001
- **商品**：加湿器 · 2L
- **状态**：已发货，运输中
- **承运商**：中通快递 78

******31
- **最新轨迹**：12 月 15 日 08:20 到达厦门转运中心

物流轨迹揽收后 24 小时内更新属正常；超过 48 小时无更新可联系人工客服查件。`,
    },
    {
      match: /多少钱|价格|优惠|活动价|便宜|价保/,
      reply: `价格与活动以商品页实时显示为准，我这边查询到：

- **加湿器 · 2L**：当前售价 ¥129，参与满 200 减 20；
- 使用优惠券或满减的订单，退款按 **实付金额** 计算，不按商品原价退还；
- 签收后 7 天内降价可申请价保，需联系人工客服办理。

如果价格与商品页不一致，以商品页为准。`,
    },
    {
      match: /^(你好|您好|在吗|hi|hello|嗨|哈喽)/i,
      reply: `你好，我是拾语客服。

我可以基于知识库回答产品、政策与售后流程问题；也可以帮你查订单物流、登记售后工单。涉及金额争议、发票补开、价保这类事项需要人工核实，我会告诉你联系入口。

想先了解什么？`,
    },
  ];

  const FALLBACK_REPLY = `这个问题我暂时没有在知识库里找到明确依据，不想给你编一个答案。

你可以换个说法再问一次，或者补充一下涉及的商品和订单情况；如果是金额争议、责任判定这类事项，建议直接联系人工客服核实：

- 在线客服：App / 小程序「我的 → 在线客服」
- 客服热线：400-800-1234`;

  function replyFor(prompt) {
    const hit = KB.find((item) => item.match.test(prompt));
    return hit ? hit.reply : FALLBACK_REPLY;
  }

  /* ---------------- 演示数据 ---------------- */

  const SUGGESTIONS = [
    { label: '退货运费谁承担？', q: '退货运费谁承担？' },
    { label: '七天无理由退货怎么算？', q: '七天无理由退货怎么算？' },
    { label: '发票怎么开？', q: '发票怎么开？' },
    { label: '配送范围与时效', q: '配送范围与时效是怎样的？' },
  ];

  function seedSessions() {
    const now = Date.now();
    const MIN = 60 * 1000;
    const startToday = startOfDay(now);
    const yesterdayAt = (h, m) => {
      const d = new Date(startToday - 24 * 60 * MIN);
      d.setHours(h, m, 0, 0);
      return d.getTime();
    };
    const build = (id, title, createdAt, question) => ({
      id,
      title,
      createdAt,
      messages: [
        { role: 'user', text: question, ts: createdAt },
        { role: 'ai', text: replyFor(question), ts: createdAt + 45000 },
      ],
    });

    return [
      build('482913', '退货运费谁承担？', now - 9 * MIN, '退货运费谁承担？'),
      build('915274', '发票怎么开？', now - 26 * MIN, '发票怎么开？'),
      build('736451', '配送范围与时效', yesterdayAt(19, 20), '你们发什么快递，多久能到？'),
      build('205863', '加湿器漏水了怎么办', yesterdayAt(10, 5), '我上周买的加湿器漏水了，能修吗？'),
    ];
  }

  function genId() {
    let id = '';
    do {
      id = String(Math.floor(100000 + Math.random() * 900000));
    } while (state.sessions.some((s) => s.id === id));
    return id;
  }

  function getActiveSession() {
    return state.sessions.find((s) => s.id === state.activeId) ?? null;
  }

  /* ---------------- 渲染：会话列表 ---------------- */

  const TRASH_ICON =
    '<svg class="icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M4 7h16M9 7V4.5h6V7M6.5 7l.8 12h9.4l.8-12M10 11v5M14 11v5"/></svg>';

  function renderSessions() {
    const sorted = state.sessions.slice().sort((a, b) => b.createdAt - a.createdAt);
    const groups = { 今天: [], 昨天: [], 更早: [] };
    for (const s of sorted) groups[dayLabel(s.createdAt)].push(s);

    let html = '';
    for (const label of ['今天', '昨天', '更早']) {
      if (!groups[label].length) continue;
      html += `<div class="group-label">${label}</div>`;
      html += groups[label]
        .map((s) => {
          const title = escapeHtml(s.title);
          const active = s.id === state.activeId ? ' active' : '';
          return `
            <div class="session-item${active}" data-id="${escapeHtml(s.id)}" role="button" tabindex="0" title="${title}">
              <span class="session-title">${title}</span>
              <span class="session-time">${shortTime(s.createdAt)}</span>
              <button class="session-del" type="button" data-del="${escapeHtml(s.id)}" aria-label="删除会话 ${title}" title="删除会话">${TRASH_ICON}</button>
            </div>`;
        })
        .join('');
    }

    if (!html) {
      html = '<div class="empty-sessions">还没有会话，点击上方「新建对话」开始。</div>';
    }
    el.sessions.innerHTML = html;

    const active = getActiveSession();
    el.topTitle.textContent = active ? active.title : '拾语客服';
    document.title = active ? `${active.title} · 拾语` : '拾语 · 智能客服（原型）';
  }

  /* ---------------- 渲染：消息区 ---------------- */

  function welcomeHtml() {
    const chips = SUGGESTIONS.map(
      (s) => `<button class="chip" type="button" data-q="${escapeHtml(s.q)}">${escapeHtml(s.label)}</button>`
    ).join('');
    return `
      <div class="welcome">
        <div class="welcome-eyebrow">拾语 · 智能客服</div>
        <h2>有什么可以帮你？</h2>
        <p>我会依据知识库回答产品、政策与售后流程问题，也可以帮你查订单、登记售后工单。涉及金额争议与责任判定的事项，会如实告诉你该走哪个人工渠道。</p>
        <div class="chips">${chips}</div>
      </div>`;
  }

  function messageHtml(msg, streaming) {
    if (msg.role === 'user') {
      return `
        <div class="msg user">
          <div class="user-bubble">${escapeHtml(msg.text)}</div>
          <div class="msg-time">${fmtTime(msg.ts)}</div>
        </div>`;
    }

    let body;
    if (streaming && !msg.text) {
      body = `<span class="thinking">正在检索知识库并生成回答<span class="dots"><i></i><i></i><i></i></span><span class="elapsed" id="thinkingElapsed">0s</span></span>`;
    } else {
      body = renderMarkdown(msg.text) + (streaming ? '<span class="caret"></span>' : '');
    }

    return `
      <article class="msg ai">
        <div class="msg-head">
          <span class="msg-author">拾语</span>
          <span class="msg-time">${fmtTime(msg.ts)}</span>
        </div>
        <div class="msg-body"${streaming ? ' data-streaming="1"' : ''}>${body}</div>
      </article>`;
  }

  function renderChat(scrollToEnd = false) {
    const session = getActiveSession();
    const messages = session?.messages ?? [];

    if (!session || messages.length === 0) {
      el.chat.innerHTML = `<div class="thread">${welcomeHtml()}</div>`;
    } else {
      let streamingIndex = -1;
      if (generating && generating.sessionId === session.id) {
        for (let i = messages.length - 1; i >= 0; i -= 1) {
          if (messages[i].role === 'ai') {
            streamingIndex = i;
            break;
          }
        }
      }
      const html = messages.map((m, i) => messageHtml(m, i === streamingIndex)).join('');
      el.chat.innerHTML = `<div class="thread">${html}</div>`;
    }

    if (scrollToEnd) {
      stick = true;
      el.jumpLatest.hidden = true;
      requestAnimationFrame(() => {
        el.chat.scrollTop = el.chat.scrollHeight;
      });
    } else {
      updateJump();
    }
  }

  /* ---------------- 滚动跟随 ---------------- */

  function scrollToBottom() {
    if (rafId) return;
    rafId = requestAnimationFrame(() => {
      rafId = 0;
      el.chat.scrollTop = el.chat.scrollHeight;
    });
  }

  function updateJump() {
    el.jumpLatest.hidden = stick || el.chat.scrollHeight <= el.chat.clientHeight + 8;
  }

  el.chat.addEventListener(
    'scroll',
    () => {
      const distance = el.chat.scrollHeight - el.chat.scrollTop - el.chat.clientHeight;
      const next = distance <= STICK_THRESHOLD;
      if (next !== stick) {
        stick = next;
        updateJump();
      }
    },
    { passive: true }
  );

  el.chat.addEventListener(
    'wheel',
    (e) => {
      if (e.deltaY >= 0 || !stick) return;
      if (el.chat.scrollHeight - el.chat.clientHeight < STICK_THRESHOLD * 2) return;
      stick = false;
      updateJump();
    },
    { passive: true }
  );

  el.jumpLatest.addEventListener('click', () => {
    stick = true;
    el.jumpLatest.hidden = true;
    scrollToBottom();
  });

  /* ---------------- 生成（模拟流式） ---------------- */

  function updateSendState() {
    if (generating) {
      el.sendBtn.disabled = false;
      return;
    }
    el.sendBtn.disabled = el.input.value.trim().length === 0;
  }

  function setGeneratingUi(on) {
    el.sendBtn.classList.toggle('stop', on);
    el.sendBtn.setAttribute('aria-label', on ? '停止生成' : '发送');
    el.sendBtn.title = on ? '停止生成' : '发送';
    updateSendState();
  }

  function clearTimers(g) {
    clearTimeout(g.thinkTimer);
    clearTimeout(g.chunkTimer);
    clearInterval(g.elapsedTimer);
  }

  function updateStreamingDom() {
    if (!generating) return;
    const session = getActiveSession();
    if (!session || session.id !== generating.sessionId) return;
    const body = el.chat.querySelector('.msg-body[data-streaming="1"]');
    if (body) {
      body.innerHTML = renderMarkdown(generating.aiMsg.text) + '<span class="caret"></span>';
    }
    if (stick) scrollToBottom();
  }

  function startGeneration(sessionId, prompt) {
    const session = state.sessions.find((s) => s.id === sessionId);
    if (!session) return;

    const aiMsg = { role: 'ai', text: '', ts: Date.now() };
    session.messages.push(aiMsg);
    generating = {
      sessionId,
      aiMsg,
      startedAt: Date.now(),
      thinkTimer: 0,
      chunkTimer: 0,
      elapsedTimer: 0,
    };
    save();
    renderChat(true);
    setGeneratingUi(true);

    generating.elapsedTimer = setInterval(() => {
      const node = document.getElementById('thinkingElapsed');
      if (node && generating) {
        node.textContent = `${Math.floor((Date.now() - generating.startedAt) / 1000)}s`;
      }
    }, 250);

    const reply = replyFor(prompt);
    // 模拟「检索知识库 + 模型首字」的等待
    generating.thinkTimer = setTimeout(() => {
      if (!generating || generating.sessionId !== sessionId) return;
      let shown = 0;
      const tick = () => {
        if (!generating || generating.sessionId !== sessionId) return;
        shown = Math.min(reply.length, shown + 1 + Math.floor(Math.random() * 3));
        generating.aiMsg.text = reply.slice(0, shown);
        updateStreamingDom();
        if (shown < reply.length) {
          generating.chunkTimer = setTimeout(tick, 14 + Math.random() * 24);
        } else {
          finishGeneration();
        }
      };
      tick();
    }, 700 + Math.random() * 500);
  }

  function finishGeneration() {
    if (!generating) return;
    const top = el.chat.scrollTop;
    clearTimers(generating);
    generating = null;
    save();
    renderChat(false);
    el.chat.scrollTop = top;
    if (stick) scrollToBottom();
    setGeneratingUi(false);
  }

  function stopGeneration(silent = false) {
    if (!generating) return;
    const g = generating;
    const top = el.chat.scrollTop;
    clearTimers(g);
    if (!g.aiMsg.text) g.aiMsg.text = '（已停止生成）';
    generating = null;
    save();
    renderChat(false);
    el.chat.scrollTop = top;
    if (stick) scrollToBottom();
    setGeneratingUi(false);
    if (!silent) toast('已停止生成');
  }

  /* ---------------- 会话操作 ---------------- */

  function autoGrow() {
    el.input.style.height = 'auto';
    el.input.style.height = `${Math.min(el.input.scrollHeight, 160)}px`;
  }

  function send(text) {
    const content = String(text ?? '').replace(/\r\n/g, '\n').trim();
    if (!content) return;
    if (generating) {
      toast('正在生成回答，请稍候或点击停止');
      return;
    }

    let session = getActiveSession();
    if (!session) session = createSession();

    const isFirstUser = session.messages.filter((m) => m.role === 'user').length === 0;
    session.messages.push({ role: 'user', text: content, ts: Date.now() });
    if (isFirstUser) session.title = truncateTitle(content);
    save();
    renderSessions();

    el.input.value = '';
    autoGrow();
    stick = true;
    el.jumpLatest.hidden = true;
    startGeneration(session.id, content);
  }

  function createSession() {
    const session = {
      id: genId(),
      title: '新对话',
      createdAt: Date.now(),
      messages: [],
    };
    state.sessions.push(session);
    state.activeId = session.id;
    save();
    renderSessions();
    renderChat(true);
    closeDrawer();
    return session;
  }

  function selectSession(id) {
    if (id === state.activeId) {
      closeDrawer();
      return;
    }
    if (generating) stopGeneration(true);
    state.activeId = id;
    save();
    renderSessions();
    renderChat(true);
    closeDrawer();
  }

  function deleteSession(id) {
    const target = state.sessions.find((s) => s.id === id);
    if (!target) return;
    if (generating && generating.sessionId === id) stopGeneration(true);
    state.sessions = state.sessions.filter((s) => s.id !== id);
    if (state.activeId === id) {
      const sorted = state.sessions.slice().sort((a, b) => b.createdAt - a.createdAt);
      state.activeId = sorted[0]?.id ?? null;
    }
    save();
    renderSessions();
    renderChat(true);
    toast('已删除会话');
  }

  /* ---------------- 弹层 ---------------- */

  function closeModal() {
    el.modalBackdrop.hidden = true;
    el.modal.innerHTML = '';
  }

  function openConfirm({ title, body, confirmText = '确认', danger = false, onConfirm }) {
    el.modal.innerHTML = `
      <h3 id="modalTitle">${title}</h3>
      <p>${body}</p>
      <div class="modal-actions">
        <button class="btn" type="button" data-close>取消</button>
        <button class="btn ${danger ? 'danger' : 'primary'}" type="button" data-confirm>${confirmText}</button>
      </div>`;
    el.modalBackdrop.hidden = false;
    const confirmBtn = el.modal.querySelector('[data-confirm]');
    confirmBtn.addEventListener('click', () => {
      closeModal();
      if (onConfirm) onConfirm();
    });
    // 危险操作默认把焦点放在「取消」上，避免回车误触
    (danger ? el.modal.querySelector('[data-close]') : confirmBtn).focus();
  }

  function openInfo() {
    const session = getActiveSession();
    el.modal.innerHTML = `
      <h3 id="modalTitle">会话信息</h3>
      <dl class="info-list">
        <dt>当前会话</dt><dd>${escapeHtml(session ? session.title : '未选择')}</dd>
        <dt>sessionId</dt><dd class="mono">${escapeHtml(session ? session.id : '-')}</dd>
        <dt>userId</dt><dd class="mono">${USER_ID}</dd>
        <dt>接口</dt><dd class="mono">POST /api/streamChat</dd>
        <dt>模型</dt><dd class="mono">deepseek-flash</dd>
      </dl>
      <p class="modal-note">userId / sessionId 由主系统在调用时传入，本模块不做登录与身份校验。此页为静态原型，回答由本地模拟生成，未请求后端。</p>
      <div class="modal-actions">
        <button class="btn primary" type="button" data-close>知道了</button>
      </div>`;
    el.modalBackdrop.hidden = false;
    el.modal.querySelector('[data-close]').focus();
  }

  el.modal.addEventListener('click', (e) => {
    if (e.target.closest('[data-close]')) closeModal();
  });

  el.modalBackdrop.addEventListener('click', (e) => {
    if (e.target === el.modalBackdrop) closeModal();
  });

  /* ---------------- 菜单 / 抽屉 / 主题 ---------------- */

  function closeMenu() {
    el.menu.hidden = true;
    el.menuBtn.setAttribute('aria-expanded', 'false');
  }

  function toggleMenu() {
    const open = el.menu.hidden;
    el.menu.hidden = !open;
    el.menuBtn.setAttribute('aria-expanded', String(open));
  }

  function openDrawer() {
    el.sidebar.classList.add('open');
    el.scrim.classList.add('show');
  }

  function closeDrawer() {
    el.sidebar.classList.remove('open');
    el.scrim.classList.remove('show');
  }

  function applyTheme(theme) {
    document.documentElement.setAttribute('data-theme', theme);
    try {
      localStorage.setItem(THEME_KEY, theme);
    } catch {
      /* ignore */
    }
    const label = theme === 'dark' ? '切换到浅色主题' : '切换到深色主题';
    el.themeBtn.setAttribute('aria-label', label);
    el.themeBtn.title = label;
  }

  function initTheme() {
    let saved = null;
    try {
      saved = localStorage.getItem(THEME_KEY);
    } catch {
      /* ignore */
    }
    applyTheme(saved === 'dark' ? 'dark' : 'light');
  }

  /* ---------------- 事件绑定 ---------------- */

  el.themeBtn.addEventListener('click', () => {
    const current = document.documentElement.getAttribute('data-theme');
    applyTheme(current === 'dark' ? 'light' : 'dark');
  });

  el.newChatBtn.addEventListener('click', () => {
    if (generating) stopGeneration(true);
    createSession();
    el.input.focus();
  });

  el.infoBtn.addEventListener('click', openInfo);

  el.drawerBtn.addEventListener('click', openDrawer);
  el.scrim.addEventListener('click', closeDrawer);

  el.menuBtn.addEventListener('click', (e) => {
    e.stopPropagation();
    toggleMenu();
  });

  document.addEventListener('click', (e) => {
    if (el.menu.hidden) return;
    if (el.menu.contains(e.target) || el.menuBtn.contains(e.target)) return;
    closeMenu();
  });

  el.menu.addEventListener('click', (e) => {
    const item = e.target.closest('[data-action]');
    if (!item) return;
    const action = item.dataset.action;
    closeMenu();

    if (action === 'info') {
      openInfo();
      return;
    }
    if (action === 'clear') {
      const session = getActiveSession();
      if (!session) return;
      if (session.messages.length === 0) {
        toast('当前会话没有消息');
        return;
      }
      openConfirm({
        title: '清空当前会话？',
        body: `将删除「${escapeHtml(session.title)}」中的 ${session.messages.length} 条消息，操作不可撤销。`,
        confirmText: '清空',
        danger: true,
        onConfirm: () => {
          const target = getActiveSession();
          if (!target) return;
          if (generating) stopGeneration(true);
          target.messages = [];
          save();
          renderChat(true);
          toast('已清空当前会话消息');
        },
      });
      return;
    }
    if (action === 'reset') {
      openConfirm({
        title: '重置演示数据？',
        body: '会清空你在本地新建的会话，并恢复 4 个示例会话。',
        confirmText: '重置',
        danger: true,
        onConfirm: () => {
          if (generating) stopGeneration(true);
          state.sessions = seedSessions();
          const sorted = state.sessions.slice().sort((a, b) => b.createdAt - a.createdAt);
          state.activeId = sorted[0]?.id ?? null;
          save();
          renderSessions();
          renderChat(true);
          toast('已重置演示数据');
        },
      });
    }
  });

  el.sessions.addEventListener('click', (e) => {
    const del = e.target.closest('[data-del]');
    if (del) {
      e.stopPropagation();
      const id = del.dataset.del;
      const target = state.sessions.find((s) => s.id === id);
      if (!target) return;
      openConfirm({
        title: '删除会话？',
        body: `「${escapeHtml(target.title)}」及其中的 ${target.messages.length} 条消息会被删除，操作不可撤销。`,
        confirmText: '删除',
        danger: true,
        onConfirm: () => deleteSession(id),
      });
      return;
    }
    const item = e.target.closest('.session-item');
    if (item) selectSession(item.dataset.id);
  });

  el.sessions.addEventListener('keydown', (e) => {
    if (e.key !== 'Enter' && e.key !== ' ') return;
    const item = e.target.closest('.session-item');
    if (!item || e.target.closest('[data-del]')) return;
    e.preventDefault();
    selectSession(item.dataset.id);
  });

  el.chat.addEventListener('click', (e) => {
    const chip = e.target.closest('.chip');
    if (chip) send(chip.dataset.q);
  });

  el.input.addEventListener('input', () => {
    autoGrow();
    updateSendState();
  });

  el.input.addEventListener('keydown', (e) => {
    if (e.key !== 'Enter' || e.shiftKey || e.isComposing) return;
    e.preventDefault();
    if (generating) {
      toast('正在生成回答，请稍候或点击停止');
      return;
    }
    send(el.input.value);
  });

  el.sendBtn.addEventListener('click', () => {
    if (generating) {
      stopGeneration();
      return;
    }
    send(el.input.value);
  });

  document.addEventListener('keydown', (e) => {
    if (e.key !== 'Escape') return;
    if (!el.modalBackdrop.hidden) {
      closeModal();
    } else if (!el.menu.hidden) {
      closeMenu();
    } else if (el.sidebar.classList.contains('open')) {
      closeDrawer();
    }
  });

  window.addEventListener('resize', () => {
    if (window.innerWidth > 900) closeDrawer();
  });

  /* ---------------- 初始化 ---------------- */

  function init() {
    const stored = loadStore();
    state = stored
      ? { sessions: stored.sessions, activeId: stored.activeId }
      : { sessions: seedSessions(), activeId: null };

    if (!state.activeId || !state.sessions.some((s) => s.id === state.activeId)) {
      const sorted = state.sessions.slice().sort((a, b) => b.createdAt - a.createdAt);
      state.activeId = sorted[0]?.id ?? null;
    }
    save();

    initTheme();
    renderSessions();
    renderChat(true);
    updateSendState();
  }

  init();
})();
