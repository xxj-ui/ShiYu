# ByteCoach 前端（React + Vite）

设计为纸感编辑风（米白纸底 / 墨黑字 / 单一赭橙强调色），浅色默认、深色可切换；交互原型见仓库根目录 `prototype/`。最初由 `src/main/resources/front/gpt.html`（单文件版）重构而来，现已按新设计重做视觉层。

## 快速开始

```bash
cd front
npm install          # 首次
npm run dev          # http://localhost:5173
```

开发期接口走 Vite 代理：`/api/*` → `http://127.0.0.1:10010`，所以**后端要先用 `mvn spring-boot:run` 起来**（`http://127.0.0.1:10010/api/gpt.html` 是旧版页面，两套可并存）。

## 目录地图

```
front/
├─ index.html                     入口 HTML（含防闪白的主题初始化）
├─ vite.config.js                 端口 5173 + /api 代理到 10010
└─ src/
   ├─ main.jsx                    挂载 React，引入两份全局样式
   ├─ App.jsx                     唯一的状态中枢：主题/会话/发送/停止/弹层
   ├─ api/
   │  └─ chatClient.js            与后端的全部契约（端点、SSE 兼容、流式读取）
   ├─ hooks/
   │  ├─ useSessions.js           会话 + 消息，localStorage 持久化
   │  ├─ useTheme.js              深/浅主题（默认浅色）
   │  └─ useToast.js              底部提示
   ├─ components/                 纯展示组件，动作靠 props 回调
   │  ├─ Sidebar.jsx              左侧栏（品牌/主题/新建/按日期分组的会话/用户入口）
   │  ├─ SessionItem.jsx          单条会话（标题 + 时间 + hover 删除）
   │  ├─ ChatPanel.jsx            右侧主区（顶栏菜单/欢迎区/消息/输入区/滚动跟随）
   │  ├─ MessageRow.jsx           一条消息（AI 正文 Markdown，用户气泡）
   │  ├─ Composer.jsx             输入区（Enter 发送、自动长高、停止生成）
   │  ├─ Thinking.jsx             等待首字节的文案 + 计时
   │  ├─ Dialogs.jsx              确认弹层 + 会话信息弹层
   │  ├─ icons.jsx                细线 SVG 图标
   │  └─ Toast.jsx
   ├─ lib/
   │  ├─ format.js                时间戳、随机 id、标题截断、日期分组
   │  └─ markdown.js              轻量 Markdown 解析（段落/列表/引用/加粗/代码）
   └─ styles/
      ├─ theme.css                主题变量（浅色默认 + 深色「夜墨纸」）
      └─ app.css                  布局与组件样式
```

**新代码放哪的口诀：**

- 要改**跟后端怎么说话**（地址、请求体、解析）→ `src/api/chatClient.js`
- 要改**状态怎么存/怎么变**（会话、消息、持久化）→ `src/hooks/*`
- 要改**长什么样** → `src/components/*`（结构）+ `src/styles/app.css`（样式）
- 要改**颜色主题** → `src/styles/theme.css`（只改变量，不改选择器）

## 与后端的接口约定

| 用途 | 方法 | 请求体 | 返回 |
|---|---|---|---|
| 真流式（当前使用） | `POST /api/streamChat` | `{userId, sessionId, prompt}` | `text/event-stream`，`data: xxx\n\n` |
| 非流式（备用） | `POST /api/chat` | 同上 | 纯文本 |
| 多 Agent | `POST /api/multiAgentChat` | 同上 | 纯文本 |

- `userId`：首次进入随机 6 位，存 `localStorage.userId`；后端按 `userId:sessionId` 隔离 Redis 记忆
- `sessionId`：新建会话时随机 6 位
- 会话列表与消息存在 `localStorage.sessions`（**与旧版 gpt.html 同 key，可以直接复用旧数据**）

### 流式输出（当前已启用）

前端默认走 `/api/streamChat`（SSE），首字节 2 s 内开始逐段出字。要退回非流式，改一行：

```js
// src/api/chatClient.js
export const CHAT_ENDPOINT = PLAIN_ENDPOINT;   // 换成 STREAM_ENDPOINT 即流式（默认）
```

两个后置条件（踩过坑，记下来）：

1. **后端 JVM 必须是 UTF-8**：JDK 17 在中文 Windows 上默认 `file.encoding=GBK`（JEP 400 是 JDK 18 才默认），流式 token 在字节转字符串时会走平台默认字符集，不固定就会导致 SSE 里中文全是乱码。项目已在 `pom.xml` 的 `spring-boot-maven-plugin` 里加了 `-Dfile.encoding=UTF-8`；**用 IDEA 点 Run 时要自己在 VM options 里补同一个参数**。
2. **SSE 必须按帧解析**：TCP 会把 `data:xxx\n\n` 拆开送达，按行 split 会丢字。`createSseParser()` 已按 `\n\n` 帧边界缓冲。
3. 生产用 Nginx 反向代理时必须 `proxy_buffering off`，否则会被攒成一整块，流式失效。

## 打包部署

```bash
npm run build          # 产物在 front/dist
```

三种接法（任选）：

1. **交给 Spring Boot 托管**：把 `dist/*` 复制到 `src/main/resources/front/`，访问 `http://127.0.0.1:10010/api/index.html`（同源，无需 CORS）
2. **前端独立部署**：`VITE_API_BASE=http://localhost:10010 npm run build`，后端 `CorsConfig` 已放行所有来源
3. **本地静态预览**：`npm run preview`（5173，走代理需后端在跑）

## 与旧版的差异

| 项目 | 旧版 gpt.html | 本版 |
|---|---|---|
| 技术 | 原生 JS + 内联样式 | React 18 + Vite + 拆分 CSS |
| 状态 | 全局 `state` 对象 + 手写重渲染 | hooks，组件按需更新 |
| 流式渲染 | 每个 chunk 直接改 DOM | chunk 只更新 `streamingText`，结束时一次性落库 |
| 接口地址 | 写死 `http://localhost:10010/api/chat` | 默认同源 `/api/chat`（可 `VITE_API_BASE` 覆盖） |
| 头像 | `./ai.png`（与 html 同目录） | 已移除头像图片，改为文字署名「拾语」 |
| 主题默认 | 深色 | 浅色纸感默认，深色可切换 |

当前交互：深浅主题切换（默认浅色）、新建/切换/删除（二次确认）会话、清空当前会话（确认）、会话信息弹层（sessionId / userId / 接口）、发送/停止生成、AI 回答轻量 Markdown 渲染、等待计时、滚动跟随与「↓ 最新」、窄屏侧栏抽屉。
