# Proposal

## Why

短期记忆只解决"同一会话内模型能看到多少历史"。会话结束、或者长会话超过 80 KB 之后，早期结论就永久不可见了——原文还在 `chat_message` 里，但没有任何路径把它读回上下文。同时用户每次开新会话都要重新自我介绍（"我是做 Java 后端的"），系统记不住。

数据库里其实已经为此留了位置，但没有任何写入点：`chat_session.summary` 列（`src/main/resources/db/schema.sql:14`）、`ChatSessionMapper.updateSummary()`（`:44-50`）定义了却从未被调用、`ChatMemoryConfig.summaryPrompt`（`config/ChatMemoryConfig.java:40`）声明了却没人读。

本变更建两块长期记忆，都只在提示词里生效、不参与知识库检索：

1. **用户档案卡**：模型通过工具自主写入的用户长期信息（职业、技术栈、偏好、约束），跨会话保留。
2. **会话摘要**：把一个会话压缩成一份结构化提要，供下次进入该会话时快速了解内容；每次更新都与已有摘要整合，一个会话只保留一份。

## What Changes

- 新增 `user_profile` 表（`(user_id, kind)` 唯一），三个工具 `save_profile` / `delete_profile` / `list_profile`，由模型自主决定调用。
- 档案卡写入受规则约束：`kind` 白名单归并、同类覆盖且 `revision + 1`、总条数 ≤12、总长 ≤300 字（超出按 `updated_at` 旧→新丢弃并注明省略条数）、**后端正则拒绝敏感信息**（手机号、身份证、`sk-`/`Bearer`、密码字段）并向模型回填拒绝原因、单轮最多写 3 条。
- 新增会话摘要：复用 `chat_session.summary` 存结构化 JSON，新增 `summary_updated_turn` / `summary_status` / `summary_revision` / `summary_updated_at` 四列。
- 摘要形态固定为 `synopsis`（≤200 字）+ `key_points[{text, turn_no}]`（≤8 条）+ `pending_work`（≤5 条）；`turn_no` 必须来自本次输入，否则整份作废。
- 摘要触发两条：会话空闲 ≥30 分钟（最终版）、距上次摘要 ≥20 轮（会话进行中的增量整合）；两者都要求 `summary_updated_turn < completed_turn`，防止空转。
- 每次生成都是**增量整合**：输入 = 旧摘要 + `summary_updated_turn` 之后的新轮次原文；输出仍是同一结构，覆盖写回，`summary_revision + 1`。
- 新增 `job/SessionSummaryJob`：`@Scheduled(fixedDelay = 60s)`，每批最多 5 个会话，只处理最近 7 天内活跃的会话；失败 3 次置 `FAILED`。
- **BREAKING（内部）**：`ai/AiChat.java:13,16` 的 `@SystemMessage(fromResource = ...)` 改为 `systemMessageProvider(Function<Object, String>)`，system 内容固定部分 + 档案卡 + 会话提要三段拼装；固定部分仍读 `system-prompt/chat-bot.txt`。
- 工具连续调用上限设为 8（`maxSequentialToolsInvocations(8)`，`ai/AiChatService.java:86-90` 处配置）。
- 新增只读接口 `GET /api/profile`，返回当前 `userId` 的全部档案卡条目。
- **连带修订** `add-short-term-memory` 的 delta spec：`chat/short-term-memory` 里"系统提示词在两轮之间完全一致"改为"系统提示词中的固定部分在两轮之间一致"。

## Capabilities

### New Capabilities

- `chat/user-profile`: 用户档案卡的工具写入、`kind` 归并与覆盖、敏感信息拒绝、注入预算与只读查询边界。
- `chat/session-summary`: 会话摘要的触发时机、增量整合、结构校验、注入边界与失败降级。

### Modified Capabilities

（无 delta 文件。`chat/short-term-memory` 的主 spec 因 `add-short-term-memory` 尚未归档而在 `openspec/specs/` 下不存在，无法写 MODIFIED；相关修订直接落在 `add-short-term-memory` 自己的 delta spec 上，两个变更一起归档时生效。）

## Impact

**代码层**（行号为当前工作区状态）

| 落点 | 变化 |
| --- | --- |
| `ai/AiChat.java:13,16` | 删除 `@SystemMessage`，改由 `AiChatService` 提供 `systemMessageProvider` |
| `ai/AiChatService.java:86-90` | 新增 system 组装装配、`maxSequentialToolsInvocations(8)`、注册档案卡工具 |
| `tool/ProfileTool.java`（新增） | `save_profile` / `delete_profile` / `list_profile` 三个 `@Tool` 方法 |
| `persist/entity/UserProfileEntity.java`、`persist/mapper/UserProfileMapper.java`、`persist/service/ProfileService.java`（新增） | 档案卡读写、`kind` 归并、覆盖与 `revision` |
| `persist/service/SessionSummaryService.java`（新增） | 摘要的筛选、增量整合、校验、写回 |
| `job/SessionSummaryJob.java`（新增） | `@Scheduled(fixedDelay = 60_000)` 扫描与限流 |
| `controller/ProfileController.java`（新增） | `GET /api/profile` |
| `memory/`（新增 system 组装器） | 固定 base + 档案卡段 + 摘提要段的拼装与长度裁剪 |
| `resources/db/schema.sql` | 见下节 DDL |
| `application.yml` | 新增 `memory.profile.*`、`memory.summary.*` 两组配置 |

**数据库**（`bytecoach` 库，`schema.sql` 幂等追加）

```sql
-- 复用 chat_session.summary 存结构化 JSON（现状无任何写入点）
ALTER TABLE chat_session ADD COLUMN IF NOT EXISTS summary_updated_turn int NOT NULL DEFAULT 0;
ALTER TABLE chat_session ADD COLUMN IF NOT EXISTS summary_status       varchar(16) NOT NULL DEFAULT 'PENDING';
ALTER TABLE chat_session ADD COLUMN IF NOT EXISTS summary_revision     int NOT NULL DEFAULT 0;
ALTER TABLE chat_session ADD COLUMN IF NOT EXISTS summary_updated_at   timestamptz;

CREATE TABLE IF NOT EXISTS user_profile (
    id                bigserial   PRIMARY KEY,
    user_id           bigint      NOT NULL,
    kind              varchar(32) NOT NULL,
    content           varchar(500) NOT NULL,
    revision          int         NOT NULL DEFAULT 1,
    source_message_id uuid,
    created_at        timestamptz NOT NULL DEFAULT now(),
    updated_at        timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uk_user_profile_kind UNIQUE (user_id, kind)
);
```

`uk_user_profile_kind` 同时充当 `user_id` 的查询索引，不额外建索引。

**接口**：新增 `GET /api/profile?userId=`（只读）；`POST /api/chat`、`POST /api/streamChat` 请求/响应契约不变，但**延迟特征变化**——模型调用工具的那几轮会先空转数百毫秒再出字。

**依赖**：无新增。文件读取用 Spring 的 `ClassPathResource`，JSON 用已有的 Jackson。

**文档**：`docs/design/会话持久化设计.md`（摘要列终于有写入点，§4 需补说明）、`docs/design/MEMORY_COMPRESSION_README.md`（压缩与摘要的分工要重写）、`docs/design/技术架构图.md`（记忆层从"Redis 压缩"改为"窗口裁剪 + 长期记忆"）。

## Out of scope

- 跨会话摘要召回（开新会话时带最近 N 个会话的摘要）。
- 档案卡的编辑界面、HTTP 写入接口（写入只走工具）。
- 历史事实的向量化召回、语义记忆。
- 摘要的多版本历史（只保留最新一份）。
- 老会话的历史摘要批量重算（只处理最近 7 天内活跃的）。
- 前端展示摘要或档案卡。

## 与既有规则的潜在冲突（需裁决）

1. **`chat/short-term-memory` 的 system 一致性要求**：该 spec 写的是"系统提示词在两轮之间完全一致"，本变更让 system 带上档案卡与摘要，因此必然变化。已在 `add-short-term-memory` 的 delta 中改为"固定部分一致"，两个变更需按顺序归档。
2. **`docs/design/MEMORY_COMPRESSION_README.md`** 描述的是旧的"TokenCountChatMemoryCompressor + 假摘要"机制，本变更新增真正的摘要，该文档需重写而非补丁。
3. **摘要长度**：ragdemo 定为 ≤1500 字自然语言，本变更为 ≤800 字结构化（synopsis 200 + 8 条要点 + 5 条待办）。差异原因是我们注入 `system`、与档案卡共享预算。
4. **`TimeTool` 已在短期记忆变更中移除**，本变更不再涉及时间获取路径，摘要 prompt 不注入当前时间。
