# Proposal

## Why

现在"模型能看到多少历史"由三条互相矛盾的规则拼成，而且失败方式是静默的：

1. **1 小时后彻底失忆**：窗口只在 Redis 里（`SpringRedisChatMemoryStore.java:31` TTL=3600 滑动），`getMessages()` 命中不到直接返回空表（`:35-44`），**没有回查数据库**。设计文档 v1.2 §7.3 写了回填链路，代码里不存在——同一会话隔夜再问，模型看不到任何历史，但 `chat_message` 里全量原文都在。
2. **token 口径错 4 倍**：`TokenCountChatMemoryCompressor.java:79` 用 `text.length() / 4` 估算，中文 1 字约 1 token，等于把 `token-threshold=6000` 读成 24000 字。同时 `max-messages=20` 总是先命中，token 判断从未生效（`application.yml:121-137`）。
3. **"摘要"不是摘要**：`TokenCountChatMemoryCompressor.java:47-56` 只拼"共 N 轮对话。"+ 前 3 条各截 50 字，全程不调模型；`summary-prompt` 配置项没有任何读取点。压缩后写进窗口的那条 SystemMessage 会把纯噪声交给模型。

另外三件事让窗口无法演进：写路径每条消息一次落库并用 Redis 分布式锁分配 `seq`（`CompressibleChatMemory.java:78-148`、`:252-288`）；`role=tool` 的行只存了 `[tool_calls]` 占位文本（`:207`），工具调用结构无法重建；提示词注入点写死为 `@SystemMessage(fromResource=...)`（`AiChat.java:12`），无法按会话拼装。

本变更只解决**短期记忆**：一个会话内，每一轮模型能看到哪些历史消息。摘要生成与用户画像属于长期记忆，另开变更。

## What Changes

- **窗口以 PostgreSQL 为唯一真相**：`messages()` 从 `chat_message` 组装，Redis 降级为窗口快照缓存。Redis 不可用时逐轮查库照常回答。
- 新增窗口组装：**整轮对齐**（user 开头，到下一条 user 前结束，整轮保留或整轮丢弃）、按 **UTF-8 字节数**计量（上限 80 KB ≈ 16000 token）、最多 **40 轮**、至少保留 **1 轮**。做成纯函数，不依赖 Spring，可单测。
- 新增版本号 `chat_session.completed_turn`：只在轮末递增，用于缓存校验；读路径在轮开始时冻结该值，轮内不变。
- Redis 快照 `chat:window:{userId}:{sessionId}`：值为 `版本号 + 组装参数指纹 + 窗口 JSON`，写入用 Lua 保证**不降级覆盖**；版本不符时**覆盖写**，不删除。
- **BREAKING**：落库粒度改为轮末统一写——轮开始写 user 一行并原子分配轮号，轮末一个事务写 ai 与 tool 行；取消/失败轮不写 ai 行、不推进 `completed_turn`。序号由轮号推导（`turn*2-1` / `turn*2+k`），**删除 Redis 分布式锁**。
- 新增 `chat_message.tool_calls jsonb`：ai 行的工具调用请求（id / name / arguments）落库，`role=tool` 行保留结果文本。**两者都不进窗口**（只存不回放）。
- 新增会话元数据：`chat_session.timezone` / `ui_lang` / `client_env`；每轮最后一条 user 消息末尾追加一句环境说明（当前时间、时区、界面语言、客户端），**不落库、不进快照**。
- 删除 `TimeTool`（`AiChatService.java:71` 的 `.tools(new TimeTool(), ...)`）：环境说明已包含当前时间，不再保留第二条获取路径。
- `/multiAgentChat` 本期不动，仍走旧路径。

## Capabilities

### New Capabilities

- `chat/short-term-memory`: 单会话窗口的读取、整轮裁剪、缓存校验、会话元数据与环境说明，以及"窗口只进提示词、不参与检索"的边界与降级行为。

### Modified Capabilities

（无。`openspec/specs/` 当前为空，本变更为新建能力。）

## Impact

**代码层**（行号为当前工作区状态；基线含未提交改动）

| 落点 | 变化 |
| --- | --- |
| `memory/CompressibleChatMemory.java` | 改为"内存缓冲 + 轮末 flush"，删 `:78-148` 的锁内流程与 `:252-288` 的锁实现；`:197-223` 增加 `tool_calls` 序列化 |
| `memory/SpringRedisChatMemoryStore.java` | 不再承担窗口真相；改由新的窗口快照缓存类接替（或本类降级为快照读写） |
| `memory/TokenCountChatMemoryCompressor.java` | 停止使用（压缩移交给长期记忆）；本变更内不再被调用 |
| `memory/`（新增） | 窗口组装纯函数、字节计量、轮对齐、快照缓存（含 Lua 写） |
| `persist/mapper/ChatMessageMapper.java` / `ChatSessionMapper.java` | 新增按会话取最近 N 轮、轮末批量写入、`completed_turn` 原子递增（`UPDATE ... RETURNING`） |
| `controller/AiChatController.java:69,85,113` | `/chat`、`/streamChat` 接入轮开始/轮末钩子；`/multiAgentChat` 保持旧路径 |
| `model/dto/ChatRequest.java` | 新增 `timezone` 字段（前端补传） |
| `ai/AiChatService.java:54-71` | `chatMemoryProvider` 参数收敛（不再需要 11 个构造参数）；删除 `TimeTool` |
| `resources/db/schema.sql` | 见下节 DDL |
| `tool/TimeTool.java` | 从工具列表移除（文件保留或删除，实现时定） |

**数据库**（`bytecoach` 库，`schema.sql` 幂等追加）

```sql
ALTER TABLE chat_session ADD COLUMN IF NOT EXISTS completed_turn int NOT NULL DEFAULT 0;
ALTER TABLE chat_session ADD COLUMN IF NOT EXISTS next_turn_seq  int NOT NULL DEFAULT 1;
ALTER TABLE chat_session ADD COLUMN IF NOT EXISTS timezone      varchar(64);
ALTER TABLE chat_session ADD COLUMN IF NOT EXISTS ui_lang       varchar(16);
ALTER TABLE chat_session ADD COLUMN IF NOT EXISTS client_env    jsonb;
ALTER TABLE chat_message ADD COLUMN IF NOT EXISTS tool_calls    jsonb;
```

不新增索引：窗口查询走已有 `idx_msg_session_seq(session_id, seq DESC)`，版本查询走已有 `uk_chat_session_user(user_id, session_id)`。

**接口**：`POST /api/chat`、`POST /api/streamChat` 请求体新增可选字段 `timezone`；缺失时默认 `Asia/Shanghai`，不报错。

**配置**：`application.yml` 的 `chat.memory.*`（`:121-137`）语义调整——`max-messages` 与 `token-threshold` 不再用于窗口裁剪，改为窗口字节上限、轮数上限、保底轮数三项。`compression.*` 与 `summary-prompt` 在长期记忆变更中重新定义。

**文档**：`docs/会话持久化设计.md` 的 §5.1（"唯一插入口是 `CompressibleChatMemory.add()`"）与 §8（"Redis 不可用 → 对话不可用"）与本变更冲突，需在实施时同步升版并留变更记录。

## Out of scope

- 会话摘要的生成、存储与注入（长期记忆，独立变更）；`16000 触发 / 12000 回落` 只属于那一期。
- 用户画像与跨会话记忆。
- 历史事实的向量化召回。
- `/multiAgentChat` 的窗口改造。
- 前端"记忆面板"或元数据展示页。
- 历史数据的清洗与迁移：老 `[tool_calls]` 行保留原样，组装窗口时直接跳过，不做回填。

## 与既有规则的潜在冲突（需裁决）

1. **`docs/会话持久化设计.md` v1.2 §5.1**：原文要求"唯一插入口是 `CompressibleChatMemory.add()`，不能放在 Controller"。本变更把轮末写入放到 Controller/Service 层，理由是该红线是为"Controller 会漏掉 AI 回答与工具结果"设的，而轮末 flush 取的是 `memory.messages()` 的完整增量，不再遗漏。需要用户确认后同步修订文档。
2. **同文档 §8 故障矩阵**："Redis 不可用 → 对话不可用（503）"。窗口真相迁到 PG 后建议改为"Redis 不可用 → 逐轮查库，对话照常"。属于行为变化，需在本变更的 spec 中明确，并同步改文档。
3. **`docs/会话持久化设计.md` §7.3 缓存回填**：本变更把回填实现为"版本校验 + 覆盖写"，与原文描述的"miss 查库回填"一致，但增加了版本与参数指纹两个校验条件，文档需补一句。
