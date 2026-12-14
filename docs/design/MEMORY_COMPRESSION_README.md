# 记忆模块设计说明（短期窗口 + 长期记忆）

> 本文替代 v1.2 时代的《分布式会话记忆压缩策略实现文档》。旧机制（`TokenCountChatMemoryCompressor`
> 按 `字符数/4` 估 token、把前 3 条消息截 50 字当摘要、只存在 Redis 列表里）已整体删除。
>
> 行为契约见 openspec：`openspec/specs/chat/short-term-memory/spec.md`（已归档）与
> `openspec/specs/chat/user-profile/`、`openspec/specs/chat/session-summary/`（档案卡 + 会话摘要）。

## 一、三层结构

```
写入                                   读取（每轮组装提示词）
────                                   ─────────────────────
chat_message（原文，唯一真相）  ──┬──> ① 窗口：最近若干整轮，80 KB / 40 轮
                                  │        命中 Redis 快照则直接用，否则回库组装
chat_session.completed_turn ──────┘
chat_session.summary（提要 JSON） ───> ② 提要段：≤800 字，段首固定"以原文为准"
user_profile（档案卡） ──────────────> ③ 档案段：≤300 字 / ≤12 条
                                          ↓
                                  system = 固定 base + 档案段 + 提要段
                                  最后一条 user 消息末尾追加环境说明
```

三条边界：

- **窗口只服务生成**，不参与知识库检索（检索只用本轮问题）。
- **提要与档案都不作为检索证据**，也不改变引用编号与条数。
- **原文永远在 `chat_message` 里**，窗口裁剪与摘要只影响"发给模型的上下文"。

## 二、短期记忆（窗口）

| 项 | 值 | 位置 |
| :--- | :--- | :--- |
| 窗口上限 | 81920 字节（≈16000 token） | `chat.memory.window.max-bytes` |
| 轮数上限 | 40 轮 | `chat.memory.window.max-turns` |
| 保底轮数 | 1 轮（单轮超上限仍保留并告警） | `chat.memory.window.min-turns` |
| 计量口径 | UTF-8 字节数，不估 token | `WindowParams` |
| 版本号 | `chat_session.completed_turn`，轮末 +1 | `ChatTurnService.finish` |
| 快照缓存 | `chat:window:{userId}:{sessionId}`，值 = 20 位定宽版本 + JSON | `WindowSnapshotCache` |
| 快照 TTL | 24 小时（命中与否只影响延迟，正确性靠版本校验） | `chat.memory.cache.ttl-seconds` |

**写入**：轮开始写 user 并原子分配轮号（`UPDATE ... RETURNING`），中间 `add()` 只进内存缓冲，
轮末一个事务写 ai/tool 行、推进 `completed_turn`、覆盖写快照。失败/取消的轮不写 ai 行，也不推进版本。

**裁剪**：按"轮"取舍（user 行开启一轮），整轮保留或整轮丢弃，窗口首条一定是 user；
`role=tool` 行与带 `tool_calls` 的 ai 行不进窗口（只落库供审计）。

**缓存一致性**：命中要同时满足"版本相等 + 参数指纹相等 + 未过期"；不满足就回库重建并覆盖写。
写入用 Lua 拒绝降级（已存版本更高时放弃），避免并发下旧窗口覆盖新窗口。

## 三、长期记忆

### 3.1 用户档案卡（`user_profile`）

- 只由模型通过 `save_profile` / `delete_profile` / `list_profile` 三个工具写入，后端不推断。
- `kind` 白名单 5 类（职业 / 技术栈 / 岗位目标 / 偏好 / 约束），别名表在
  `memory.profile.kind-aliases`，同 kind 覆盖且 `revision + 1`。
- 写入前检查：长度 ≤200 字；命中手机号 / 身份证 / `sk-` / `Bearer` / `password=xxx` 一律拒绝并回填原因。
- 单轮最多写 3 条（`memory.profile.max-writes-per-turn`），工具连续调用上限 8 次。
- 注入 `system` 的档案段：条数 ≤12、总长 ≤300 字，超出按 `updated_at` 旧→新丢弃并注明"另有 N 条已省略"。
- 只读接口：`GET /api/profile?userId=`。

### 3.2 会话摘要（`chat_session.summary`）

- 存储形态：结构化 JSON `{"synopsis","keyPoints":[{"text","turnNo"}],"pendingWork":[]}`，
  `turn_no` 必须来自本次输入 —— 这是唯一能自动发现"模型编造"的校验。
- 触发：`SessionSummaryJob` 每分钟扫一次，满足任一条件即处理
  - 空闲 ≥30 分钟（最终版）
  - 距上次摘要 ≥20 轮（会话进行中的增量整合）
  - 共同前提：`completed_turn > summary_updated_turn`（空转保护）且最近 7 天内活跃
- 整合方式：输入 = 旧提要 + 上次覆盖之后的新轮次（只取 user/ai 文本），输出覆盖写回，`revision + 1`；
  一个会话只保留一份。
- 限制：每批 5 个会话；失败累计 3 次置 `FAILED` 不再自动重试；`RUNNING` 超过 10 分钟回收为 `PENDING`。
- 注入：只要会话有摘要就注入 `system` 的提要段（≤800 字），段首固定声明
  "以下是本会话早前内容的提要，可能与历史消息重复；两者不一致时以历史消息原文为准"。
- 模型：`summaryChatModel`（温度 0，`max-output-tokens=2000`），与对话模型分开配置。

### 3.3 提示词组装

```
[固定 base：system-prompt/chat-bot.txt]
[用户档案段]
[本会话提要段]

最后一条 user 消息：
问题：…
（当前时间 2026-12-13 12:20，时区 Asia/Shanghai，界面语言 zh-CN，客户端 Windows · Chrome · 桌面）
```

环境说明**不落库、不进快照**：落库的是用户原始提问，快照里存的也是原文，说明每轮重新生成。

## 四、退化行为

| 故障 | 表现 | 处理 |
| :--- | :--- | :--- |
| Redis 不可用 | 对话照常（仅变慢） | 窗口逐轮查库组装，记 `window.cache.fail` 指标 |
| 摘要生成失败 | 用户无感 | 保留旧提要，`summary_attempts + 1`，下一轮扫描重试 |
| 摘要任务卡死 | 无感 | 启动与每次扫描前回收 `RUNNING` 超时记录 |
| 档案卡写库失败 | 回答照常 | 工具回填失败原因给模型，本轮继续作答 |
| 数据库不可用 | 本轮拒绝 | 提问写不进去就不调模型（与 Redis 故障区分开） |

## 五、主要代码位置

```
memory/
  WindowChatMemory.java        短期窗口的 ChatMemory 实现（无状态）
  TurnContext / TurnBuffer     轮上下文与写入缓冲（seq = epochMillis*1000 + 轮内下标）
  TurnContextHolder            线程内 ThreadLocal + 按 memoryId 的注册表（流式回调跨线程取上下文）
  window/                      WindowAssembler（纯函数）、WindowParams、快照缓存与 Redis 实现
  env/                         会话元数据解析与环境说明
  profile/                     kind 归一、敏感信息检查、档案段渲染
  summary/                     提要结构、校验、提示词
  prompt/SystemPromptAssembler 固定 base + 档案段 + 提要段
ai/
  TurnBoundTools               工具注册表：执行前按 memoryId 把轮上下文借给当前线程
                               （流式入口的工具跑在模型客户端线程上，ThreadLocal 已丢）
persist/
  service/ChatTurnService      轮开始 / 轮末提交
  service/ProfileService       档案卡读写与注入文本
  service/SessionSummaryService 摘要筛选、增量整合、校验、写回
  entity|mapper/               两张表（chat_message / chat_session / user_profile）
job/
  SessionSummaryJob            每分钟扫描
controller/
  ProfileController            GET /api/profile
```
