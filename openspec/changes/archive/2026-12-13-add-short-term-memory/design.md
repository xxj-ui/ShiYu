# Design

## Context

动机见 `proposal.md` 的 Why；行为契约见 `specs/chat/short-term-memory/spec.md`。这里只记约束和取舍。

**框架约束（决定了几件事能不能做）**

- LangChain4j 1.1.0 的 `ChatMemory` 由框架驱动：`add()` 每条消息调一次，`messages()` 在每次模型调用前调一次（含工具轮），我们只能控制这两个方法的实现。
- `ai/AiChat.java:12` 用 `@SystemMessage(fromResource = "system-prompt/chat-bot.txt")`，该注解在构建期被翻成 `AiServiceContext.systemMessageProvider`（反编译 `DefaultAiServices` 确认）。builder 上的钩子签名是 `systemMessageProvider(Function<Object, String>)`，入参是 memoryId —— 可按会话算 system，但必须放弃注解并自己读 resource。
- 窗口内容即下一轮请求的消息列表：`messages()` 返回什么，模型就看到什么。没有"存下来但不回放"的独立通道。
- 流式调用里 user 消息由框架在 `messages()` 之前 `add()` 进来，所以窗口必须包含本轮 user，否则请求缺少用户消息。

**部署约束**

单实例、单机、无鉴权（`userId` 由请求传入）。PostgreSQL 分两库：`dp`（pgvector）与 `bytecoach`（业务表）。`chat_message` 已有 `idx_msg_session_seq(session_id, seq DESC)`，`chat_session` 已有 `uk_chat_session_user(user_id, session_id)`，本变更不新增索引。

## Goals / Non-Goals

**Goals**

- 窗口内容可预测、可单测：给定消息列表与参数，输出固定。
- 会话闲置超过 Redis TTL 后仍能恢复历史。
- 缓存跨轮命中；测量指标能看出命中率。
- 删掉 `memory/` 里那套读改写锁。

**Non-Goals**

- 摘要、画像、跨会话记忆（长期记忆变更）。
- 工具调用轨迹的模型回放。
- 历史数据的迁移与清洗。

## Decisions

### D1 窗口真相源改到 PostgreSQL

Redis 的 TTL 决定了"1 小时即失忆"，而 `chat_message` 里本来就有全量原文（`persist/` 已在写），只是没人读回来。窗口从库组装，Redis 降级为派生缓存。

代价：每轮一次消息查询（命中缓存时仍要读一次会话行拿版本）。已有索引下为 1~3 ms，接受。

放弃的备选：**Redis 与 PG 双写**（一致性成本高于收益）、**继续 Redis 为真相只延长 TTL**（根因没解决，只是把失忆推迟）。

### D2 版本号用"已完成轮数"，在轮开始时冻结

缓存是否有用，取决于版本号多久变一次。按消息递增（如 `message_count`）意味着每轮至少变 3 次，跨轮必然不命中；按轮递增则一轮稳定、轮末才变。

实现：`chat_session.completed_turn`，只在成功轮结束时 +1。轮开始用一条语句同时分配轮号、更新元数据并取回冻结版本：

```sql
UPDATE chat_session
   SET next_turn_seq = next_turn_seq + 1, last_active_at = now(),
       timezone = ?, ui_lang = ?, client_env = ?
 WHERE user_id = ? AND session_id = ?
RETURNING completed_turn AS version, next_turn_seq - 1 AS turn_no;
```

放弃的备选：`message_count`（间隔太细）、`max(seq)`（多一次聚合，且语义是"最后一条消息"而非"最后完成的轮"）、单独的 `history_version` 列（与 `completed_turn` 重复，多一列多一处不一致可能）。

### D3 缓存采用 write-through，不是 cache-aside

命中率算术：

| 策略 | 轮 N 末 | 轮 N+1 开始 | 结果 |
| --- | --- | --- | --- |
| cache-aside | 只落库，不动缓存 | 版本已变，缓存是上一版 | 跨轮 0 命中，只在轮内工具轮复用 |
| write-through | 落库后立即写快照（新版本） | 版本与快照一致 | 跨轮命中 |

所以快照写入点固定在轮末提交之后，与 `completed_turn + 1` 同一个逻辑单元。写快照失败只记日志，不影响该轮结果。

放弃的备选：**不缓存**（少一个类，但失去多实例共享与命中指标；本变更保留缓存但把它的失效路径写死）。

### D4 缓存校验为三元组，写入用 Lua 拒绝降级

条目内容：`版本号(20 位定宽十进制) + '\n' + JSON{参数指纹, validUntil, messages}`。

- 读：版本相等 && 参数指纹相等 && 未过期 → 采用；否则视为未命中，**覆盖写**，不删除。
- 写：`if 已存版本 > 待写版本 then 放弃`，其余情况覆盖。定宽十进制保证字符串比较等于数值比较。

参数指纹 = 窗口字节上限 + 轮数上限 + 保底轮数 + 计量口径版本。配置改了但版本号没变时，靠它让旧快照失效。

放弃的备选：**不一致就删除**（多一次往返；并发下 A 的 `DEL` 会删掉 B 刚写入的新快照）、**只比版本**（改参数后错误命中）。

### D5 落库粒度改为轮末统一提交

现状每条消息一次 `insertIgnore` 并用 Redis 锁串行化，一轮 4~5 次事务；新方案轮开始写 user 一行，轮末一个事务写 ai 与 tool 行。

- 事务数从 4~5 降到 2。
- 失败/取消的轮不写 ai 行、不推进 `completed_turn`，窗口天然干净（现状会把半截轮带进上下文）。
- 轮边界只有 Controller/Service 知道，所以写入点从 `CompressibleChatMemory.add()` 上移到 Controller 的 `try/finally`。

代价与冲突：推翻了 `docs/会话持久化设计.md` v1.2 §5.1 的红线。该红线的原始目的是"Controller 会漏掉 AI 回答与工具结果"——轮末 flush 取的是 `memory.messages()` 的完整增量，不再遗漏。实施时同步升版文档。

放弃的备选：**保持逐条落库 + 只改版本号**（半截轮留在库里，靠窗口过滤兜，但 `proposal.md` 里"失败轮不入历史"这条就退化成尽力而为）。

### D6 序号保持时间戳推导，删掉分布式锁

现状锁的唯一职责是"读全量 → append → 按下标分配 seq"这段读改写。新方案里每轮的消息先落内存缓冲（请求内私有），序号取 `epochMilli * 1000 + 轮内下标`，不再依赖共享列表长度，因此不需要锁。

`seq` 只承担排序，唯一性仍由 `message_id` 主键保证。同一会话并发请求可能在同一毫秒生成相同 `seq`，只影响排序精度，窗口按 `user` 行切分轮次不受影响。

放弃的备选：**`turn_no * 1000 + idx`**（序号更整齐，但与库中已有的毫秒级 seq 混在同一会话会乱序，需要迁移历史数据）、**继续用锁**（纯负担）。

### D7 窗口只含用户提问与最终回答

工具返回行与带 `tool_calls` 的 ai 行都不进窗口。

- 协议层：OpenAI 兼容接口要求 `role=tool` 紧跟带 `tool_calls` 的 assistant，且 `tool_call_id` 匹配。库里只存了 `[tool_calls]` 占位文本，重建不出合法请求，硬拼会 400。
- 预算层：一轮里的工具往返通常比最终答案长，回放会把窗口吃掉大半。
- 历史数据层：老行没有结构化工具调用，本来也重建不了。

`tool_calls jsonb` 仍然写入，供审计与将来的离线评测；只是不参与组装。

放弃的备选：**补 `tool_execution_id` 列做真重建**（保真度最高，但为一条不进上下文的通路付表结构与协议复杂度）、**把工具结果内联成文本回放**（保真度中等，但会改写消息边界）。

### D8 环境说明拼在最后一条用户消息末尾

三种注入位对比：

| 位置 | 代价 |
| --- | --- |
| `system` + `systemMessageProvider` | 放弃 `@SystemMessage`、自己读 resource；system 每轮变化，前缀不稳定 |
| 窗口首条 `SystemMessage` | 请求里出现两条 system，兼容性需实测 |
| 最后一条 `user` 消息末尾 | 一定有效；需要保证组装顺序"问题 → 资料 → 环境说明" |

选第三种。且说明只在组装阶段追加：`add()` 收到的是原始 prompt（落库也是原文），快照里存的也是原文，所以历史不会带着旧时间戳回放。

系统提示词里加一条固定规则，约束该说明只用于时间基准与回答篇幅，不改变事实与引用（内容见 proposal）。

### D9 删除 TimeTool

环境说明已经提供当前时间。保留工具会让模型在同一信息上有两条获取路径，行为不可预测。MCP 工具与 `RagTool`/`EmailTool` 的工具调用叙事不受影响。

### D10 缓存键与有效期

键：`chat:window:{userId}:{sessionId}`。TTL 24 小时。有效期只影响冷会话第一轮是否命中，不影响正确性——版本与参数校验才是正确性保障。

## Risks / Trade-offs

| 风险 | 缓解 |
| --- | --- |
| 流式异常路径漏掉轮末 flush，导致该轮不落库 | flush 放在 `try/finally`；加一条"轮结束但未 flush"的计数器与告警日志 |
| 忘记轮末写快照后，系统退化为 cache-aside（仍正确但变慢） | 缓存命中/未命中打点到 Prometheus，命中率长期为 0 即为该缺陷 |
| 单轮提问+回答超 80 KB，窗口仍可能撞模型上限 | 保底 1 轮 + 告警；真正的裁剪由长期记忆的摘要承接 |
| 同一会话并发两请求，各自持独立缓冲，彼此看不到对方未提交的轮 | 轮号由数据库原子分配，不冲突；可在日志里记录同会话并发 |
| Lua 版本比较依赖 20 位定宽，位数溢出 | 20 位十进制到约 10^20，实际不可达；实现处注释说明 |
| 老数据 `[tool_calls]` 行与新 `tool_calls` 行混存 | 组装时统一跳过，不做迁移 |
| 数据库不可用导致提问写不进去 | 按 spec 拒绝本轮（不调模型），与"Redis 挂照常回答"区分开 |

## Migration Plan

1. `schema.sql` 幂等追加五列（`ALTER TABLE ... ADD COLUMN IF NOT EXISTS`），启动时随 `spring.sql.init.mode=always` 自动执行。
2. 老数据不回填：`completed_turn` 默认 0，首轮读到的版本是 0，缓存必然未命中一次，随后正常。
3. 上线顺序：先 `/streamChat`（前端在用），观察命中率与"未 flush"计数；再 `/chat`；`/multiAgentChat` 不动。
4. 回滚：新增窗口组装与缓存两个类为独立 Bean，旧 `CompressibleChatMemory` 路径保留到验证通过后再删；出问题切回旧 Bean 即可，DDL 新列可保留（有默认值，不影响旧逻辑）。

## Open Questions

- 缓存 TTL 24 小时是否合适：冷会话多、每轮首次必查库的场景下可再调，不影响行为契约。
