# Design

## Context

动机见 `proposal.md` 的 Why，行为契约见 `specs/chat/user-profile/spec.md` 与 `specs/chat/session-summary/spec.md`。这里只记约束与取舍。

**已有约束（来自当前代码与短期记忆变更）**

- 短期记忆已把窗口真相迁到 PostgreSQL，并在轮末统一提交、维护 `chat_session.completed_turn`。本变更复用这两个能力：摘要的"覆盖到第几轮"就是 `completed_turn` 的读数。
- `ai/AiChat.java:13,16` 目前用 `@SystemMessage(fromResource = "system-prompt/chat-bot.txt")`。LangChain4j 1.1.0 的 builder 提供 `systemMessageProvider(Function<Object, String>)`，入参是 memoryId —— 这是唯一能"按会话拼 system"的官方钩子，代价是放弃注解、自己读 resource。
- 项目已开启 `@EnableScheduling`（`InfiniteChatAgentApplication.java:10`），`job/RagAutoReloadJob.java:20` 是现成的 `@Scheduled` 范例；没有引入外部队列或消息中间件的计划。
- 没有用户表，`userId` 由 `ChatRequest` 传入且无鉴权；档案卡按这个 `userId` 归属，伪造风险在作品集项目里接受。
- `chat_session.summary`（`resources/db/schema.sql:14`）已存在但没有任何写入点，本变更把它用起来。

## Goals / Non-Goals

**Goals**

- 两块记忆的写入、读取、注入、降级四条路径都能单测。
- 摘要成本可预测：一个会话的模型调用次数与轮数线性相关，且历史积压不会在启动时爆发。
- 档案卡与摘要都只在提示词里生效，与 RAG 检索彻底隔离。

**Non-Goals**

- 跨会话的摘要召回、语义记忆、多版本摘要。
- 档案卡的编辑界面与 HTTP 写接口。
- 摘要的向量化或检索参与。

## Decisions

### D1 档案卡用行式表，不用一条 JSONB

`user_profile(user_id, kind)` 唯一。归并、覆盖、按 `updated_at` 淘汰都按 `kind` 定位，行式可以直接用 `ON CONFLICT (user_id, kind) DO UPDATE` 一条语句完成覆盖并 `revision + 1`。

放弃的备选：**一条 JSONB 存全部**（读一次就能取全，但覆盖要读—改—写，并发下会丢更新，且无法用唯一约束保护 `kind`）。

### D2 敏感信息靠后端正则兜底，不只靠 prompt

prompt 里写"不许写密钥"只能降低概率，模型仍可能在用户主动提供时照抄。所以写入前做一层正则检查（手机号、身份证、`sk-`、`Bearer `、密码字段名），命中即拒绝并向模型回填原因。

这不是安全措施（用户自己贴进来的敏感信息已经进了对话），而是**防止它被长期固化到档案卡里**，让"一次误说"变成"永久记住"。

### D3 `kind` 白名单 + 别名映射放配置

白名单：职业 / 技术栈 / 岗位目标 / 偏好 / 约束。别名表（`工作`、`职业` → 职业）放 `application.yml`，不硬编码。写白名单外的 `kind` 直接拒绝并回填——比自动新增 `kind` 可控，避免档案卡碎片化成 30 条近义条目。

### D4 system 注入改用 `systemMessageProvider`

三段拼装：

```
[固定 base：读 system-prompt/chat-bot.txt]
[档案段：≤300 字，条数 ≤12]
[提要段：≤800 字，段首固定声明]
```

选它的理由：档案卡与摘要都是"系统告诉模型的事实"，不是用户这轮说的话；而且只有这个钩子能拿到 memoryId，从而按会话取摘要。

放弃的备选：

- **保留 `@SystemMessage`，把两段塞进最后一条 user 消息**：改动最小，但会和"环境说明"挤在同一位置，模型容易把档案当成用户本轮的输入。
- **在窗口最前面加一条独立 SystemMessage**：请求里出现两条 system，DeepSeek 与通义是否都接受需要实测，不值得为省一次改造去赌兼容性。

代价：system 每轮都可能变化。本项目没有 prompt 前缀缓存诉求，可接受；排查时以"固定部分"为准。

### D5 摘要用结构化轻量格式

`synopsis`（≤200 字）+ `key_points[{text, turn_no}]`（≤8 条）+ `pending_work`（≤5 条）。

选它的理由：`turn_no` 可以做强校验（必须来自本次输入），这是唯一能自动发现"模型编造"的手段；自然语言摘要只能靠人看。

放弃的备选：**三段自然语言（ragdemo 的做法）**——注入简单，但无法校验，且和档案卡共享 system 预算时，长度失控没有兜底。

### D6 增量整合，不做全量重算

第二次生成时输入 = 旧摘要 JSON + `summary_updated_turn` 之后的新轮次原文。

代价：误差会累积（摘要的摘要）。缓解手段是结构里保留 `turn_no`，且 `pending_work` 条目要求可指回轮次；如果某条旧结论已无法对应任何轮次，模型被要求丢弃它。这一点写进 prompt，不做代码校验。

放弃的备选：**每次全量重算**——更准，但 100 轮会话每次 6 万 token，且同一会话两版摘要会明显漂移，用户回来看到的提要和上次不一致。

### D7 复用 `chat_session.summary` 存 JSON，不建新表

一个会话一份摘要，天然就是 `chat_session` 上的属性。加四列而不是建表：`summary_updated_turn`（幂等 + 增量边界）、`summary_status`（PENDING/RUNNING/READY/FAILED）、`summary_revision`（覆盖次数）、`summary_updated_at`。

放弃的备选：**独立 `session_summary` 表**（为多版本、多模型预留），当前没有这个需求，多一张表多一处 join。

### D8 一个定时任务管两个触发条件

```
每分钟扫描：
  条件A  last_active_at < now() - 30min
  条件B  completed_turn - summary_updated_turn >= 20
  共同前提：summary_updated_turn < completed_turn AND summary_status IN ('PENDING','FAILED') AND last_active_at > now() - 7d
  LIMIT 5
```

两个条件做的事完全一样（旧摘要 + 新轮次 → 新摘要），拆成两个任务会变成两套幂等逻辑，且会互相覆盖同一会话的摘要。

`summary_updated_turn < completed_turn` 是空转保护：没有新轮次就不重复调用模型。

放弃的备选：**轮末同步触发 20 轮兜底**（实时性更好，但把模型调用塞回请求路径，与 spec 里"摘要只能由后台任务生成"冲突）。

### D9 限流与范围

- 每批 5 个会话：单次扫描最多 5 次模型调用，避免定时任务本身成为负载源。
- 只处理最近 7 天内活跃的会话：防止上线时把库里的历史会话全量总结一遍（成本突增）。
- 并发保护：`UPDATE chat_session SET summary_status='RUNNING' WHERE ... AND summary_status IN ('PENDING','FAILED')` 返回影响行数为 1 才处理，天然互斥。
- 卡死回收：启动时把 `RUNNING` 且 `summary_updated_at` 超过 10 分钟的记录退回 `PENDING`。

### D10 摘要总是注入（含声明）

只要会话有摘要就注入，不做"窗口是否被裁"的判断。代价是 20 轮左右的会话里，摘要与窗口原文重复；因此段首固定声明"以历史消息原文为准"，避免模型把提要当新信息。

放弃的备选：**仅当窗口被裁时注入**（更省 token，但要额外判断窗口首条轮号，且用户明确要求总是注入）。

### D11 失败只影响摘要，不影响对话

摘要链路完全在后台：生成失败 → `FAILED` + 次数 +1 → 旧摘要与旧 `summary_updated_turn` 原样保留 → 下一轮扫描再试，累计 3 次后永久停止自动处理。

### D12 摘要与 RAG 严格隔离

摘要与档案卡都不进检索 query，也不出现在参考资料区。实现上它们只出现在 system 组装处，`RagTool` 的入参来自模型，不读这两块内容。

## Risks / Trade-offs

| 风险 | 缓解 |
| --- | --- |
| 增量整合的误差累积（摘要的摘要） | 结构里保留 `turn_no`；prompt 要求无法对应轮次的旧结论必须丢弃；≥3 次整合后建议全量重算（后续可加） |
| `systemMessageProvider` 改造影响所有对话入口 | 固定部分先与旧 `@SystemMessage` 输出逐字比对（单测断言读取到的 resource 内容一致）；改造后 `/multiAgentChat` 也走同一 provider，需回归 |
| system 每轮变化，排查困难 | 日志分别打印三段长度（base / profile / summary），不含正文 |
| 正则漏网导致敏感信息入库 | 双层：prompt 约束 + 正则拒绝；档案卡只读接口便于事后人工核查 |
| 7 天范围导致老会话永不总结 | 明确的产品取舍；需要时可手工触发（本期不做接口） |
| 摘要注入让每轮多 ~800 字 | 明确的上限，且不随会话增长；超过上限的摘要按结构截断（先丢 `pending_work`，再丢 `key_points` 末尾） |
| 模型滥用工具（反复调 `list_profile`） | `maxSequentialToolsInvocations(8)` + 单轮写入 ≤3 |
| `RUNNING` 状态卡死 | 启动时回收超过 10 分钟的 `RUNNING`；每分钟扫描前也做一次 |

## Migration Plan

1. `schema.sql` 幂等追加 `user_profile` 表与 `chat_session` 四列，随启动执行。
2. 老会话 `summary_status` 默认 `PENDING`、`summary_updated_turn` 默认 0，但受"最近 7 天活跃"限制，不会在上线后被批量处理。
3. `@SystemMessage` → `systemMessageProvider` 是行为外观变化：上线前用单测比对"固定部分与资源文件一致"；上线后看日志三段长度是否符合预期（档案段为空时不出现）。
4. 回滚：档案卡与摘要都在独立 Service 与 Job 中，把 `systemMessageProvider` 里的两段拼装去掉即可回到"只有固定 base"的行为；DDL 新表新列可保留。

## Open Questions

- `kind` 别名表的具体词条（`工作 / 职业 / 岗位 / 方向` 等的映射），可以在实现时按实际对话归纳，不影响结构。
- 摘要的 `synopsis` 是否要包含"这个会话属于什么主题"一行，用于将来的会话列表展示；本期只做内部注入，可后加。
