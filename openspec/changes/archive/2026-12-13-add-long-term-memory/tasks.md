# Tasks

## 1. 数据库与配置

- [x] 1.1 在 `schema.sql` 幂等追加 `user_profile` 表与 `chat_session` 四列（`summary_updated_turn` / `summary_status` / `summary_revision` / `summary_updated_at`），验证方式：对本地 `bytecoach` 库连续执行两次 `schema.sql` 均不报错，`\d user_profile` 与 `\d chat_session` 能看到新结构
- [x] 1.2 `application.yml` 新增 `memory.profile.*`（`max-items: 12`、`max-chars: 300`、`max-writes-per-turn: 3`、`kind-whitelist`、`kind-aliases`）与 `memory.summary.*`（`idle-minutes: 30`、`turns-threshold: 20`、`max-chars: 800`、`batch-size: 5`、`active-days: 7`、`max-attempts: 3`、`temperature: 0`），验证方式：配置类 `@PostConstruct` 打印全部取值，由用户启动后确认无缺项
- [x] 1.3 新增配置类（`config/MemoryConfig` 或并入 `ChatMemoryConfig`）绑定上述两组配置，验证方式：单测断言绑定结果与 `application.yml` 一致

## 2. 档案卡

- [x] 2.1 新增 `UserProfileEntity` / `UserProfileMapper`：`selectByUser`、`upsert`（覆盖内容、`revision + 1`、更新 `source_message_id`）、`deleteByKind`，验证方式：单测对同一 `kind` 连写两次，断言只有一行且 `revision=2`
- [x] 2.2 实现 `kind` 归并（小写、别名映射、白名单校验），验证方式：表驱动单测覆盖 `工作→职业`、`职业→职业`、白名单外被拒
- [x] 2.3 实现敏感信息检查（手机号、身份证、`sk-`、`Bearer `、密码字段名），验证方式：表驱动单测覆盖六类样本，全部命中拒绝
- [x] 2.4 新增 `tool/ProfileTool`：`save_profile` / `delete_profile` / `list_profile` 三个 `@Tool` 方法，单轮写入计数超过 3 时拒绝并回填原因，验证方式：单测模拟连续 4 次 `save_profile`，第 4 次返回拒绝
- [x] 2.5 `ai/AiChatService` 注册 `ProfileTool` 并设置 `maxSequentialToolsInvocations(8)`，验证方式：启动日志中出现工具清单与上限值（由用户启动后确认）
- [x] 2.6 新增 `controller/ProfileController` 的 `GET /api/profile?userId=`，验证方式：单测断言返回结构与数据库条数一致，且不提供 PUT/POST/DELETE

## 3. 系统提示词组装

- [x] 3.1 新增 system 组装器：读 `system-prompt/chat-bot.txt` 作为固定部分，拼档案段与提要段，验证方式：单测断言固定部分与资源文件内容逐字一致
- [x] 3.2 `ai/AiChat.java` 删除两处 `@SystemMessage`，`AiChatService` 改用 `systemMessageProvider(Function<Object, String>)`，验证方式：编译通过；`/chat` 与 `/streamChat` 均能得到非空 system（单测断言 provider 返回非空）
- [x] 3.3 档案段实现长度与条数裁剪（超过 300 字或 12 条时按 `updated_at` 旧→新丢弃并追加「另有 N 条已省略」），验证方式：单测覆盖 15 条/420 字场景，断言输出长度与省略提示
- [x] 3.4 提示词组装日志分别打印三段长度（base / profile / summary），不含正文，验证方式：单测断言日志内容不含任何档案或摘要原文

## 4. 会话摘要生成

- [x] 4.1 新增 `SessionSummaryService` 的筛选查询（条件 A 空闲 30 分钟、条件 B 距上次 ≥20 轮、空转保护、最近 7 天活跃、`LIMIT 5`），验证方式：用造数单测断言四种会话各被查询/跳过的结果
- [x] 4.2 实现增量输入拼装：旧摘要 JSON + `summary_updated_turn` 之后的新轮次，只取 `role in (user, ai)` 的文本，验证方式：单测断言输入中不含 `role=tool` 行与 `[tool_calls]` 占位
- [x] 4.3 实现摘要 prompt 与结果校验（三段结构、长度上限、`key_points.turn_no` 必须属于本次输入轮次），验证方式：单测喂入编造 `turn_no` 与超长输出，断言整份作废
- [x] 4.4 实现写回：覆盖 `summary`、`summary_updated_turn`、`summary_revision + 1`、`summary_updated_at`、`summary_status='READY'`，验证方式：单测连续两次生成，断言 `revision` 递增且仍只有一份
- [x] 4.5 单测覆盖"无新增轮次不调用模型"与"生成失败保留旧摘要"，验证方式：`mvn -Dtest=SessionSummaryServiceTest test` 全绿

## 5. 定时任务

- [x] 5.1 新增 `job/SessionSummaryJob`，`@Scheduled(fixedDelay = 60_000)`，用 `UPDATE ... WHERE summary_status IN ('PENDING','FAILED')` 的返回行数做抢占，验证方式：单测并发调用两次，断言同一会话只被处理一次
- [x] 5.2 实现 `RUNNING` 卡死回收（超过 10 分钟退回 `PENDING`），启动时与每次扫描前各执行一次，验证方式：单测造一条 11 分钟前的 `RUNNING`，断言被回收
- [x] 5.3 实现失败计数与终止（累计 3 次置 `FAILED` 并打告警日志），验证方式：单测模拟三次失败，断言状态与日志关键字
- [x] 5.4 任务整体日志（本次扫描命中数、处理数、跳过数、耗时），验证方式：一轮扫描后日志出现 `summary job scanned=N processed=M skipped=K` 一行

## 6. 文档

- [x] 6.1 更新 `docs/design/会话持久化设计.md`：在 §4 补一句 `chat_session.summary` 的写入点（摘要任务），在变更记录加一行，验证方式：版本号与变更记录一致
- [x] 6.2 重写 `docs/design/MEMORY_COMPRESSION_README.md`：说明"窗口裁剪（短期）"与"会话摘要（长期）"的分工，旧的 `TokenCountChatMemoryCompressor` 机制标注为已废弃，验证方式：文中不再出现"压缩后摘要写入 Redis 列表"这类描述
- [x] 6.3 更新 `docs/design/技术架构图.md` 的记忆层：Redis 只存窗口快照、摘要与档案卡在 PG、system 三段拼装，验证方式：文档描述与 `design.md` D4/D7 一致

## 7. 集成验证（需用户启动后执行）

- [x] 7.1 会话 A 里说「我是做 Java 后端的」，验证方式：`user_profile` 出现一行 `kind=职业`，日志显示 `save_profile` 被调用
- [x] 7.2 新开会话 B 问「我是做什么的」，验证方式：回答能说出 Java 后端，且日志中 system 三段长度为 profile 段非 0
- [x] 7.3 让模型尝试写入手机号，验证方式：`user_profile` 无新增行，日志出现敏感信息拒绝记录
- [x] 7.4 造一个 20 轮的会话（可用脚本灌 `chat_message`），等待扫描，验证方式：`chat_session.summary` 非空、`summary_updated_turn` 等于 `completed_turn`、`summary_status='READY'`
- [x] 7.5 回到该会话继续提问，验证方式：日志 system 的 summary 段长度非 0，且回答能引用到早期轮次内容
- [x] 7.6 造一条 8 天前活跃、从未生成摘要的会话，验证方式：扫描日志的 `skipped` 计数包含它，且其 `summary_status` 保持 `PENDING`
