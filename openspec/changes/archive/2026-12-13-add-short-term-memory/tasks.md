# Tasks

## 1. 数据库与配置

- [x] 1.1 在 `src/main/resources/db/schema.sql` 幂等追加六列（`chat_session.completed_turn / next_turn_seq / timezone / ui_lang / client_env`、`chat_message.tool_calls`），验证方式：对本地 `bytecoach` 库连续执行两次 `schema.sql` 均不报错，`\d chat_session` 与 `\d chat_message` 能看到新列
- [x] 1.2 `model/dto/ChatRequest.java` 新增可选字段 `timezone`，验证方式：编译通过 + 单测断言 Jackson 反序列化时字段缺失为 `null` 且不抛异常
- [x] 1.3 `application.yml` 的 `chat.memory.*` 改为窗口参数（`window.bytes: 81920`、`window.max-turns: 40`、`window.min-turns: 1`、`cache.ttl-seconds: 86400`），验证方式：`ChatMemoryConfig` 增加字段并在 `@PostConstruct` 打印，由用户启动后确认日志中出现这四项
- [x] 1.4 在 `application.yml` 的 system prompt 资源文件中加入环境说明的使用规则（只用于时间基准与篇幅，不改变事实与引用），验证方式：读 `resources/system-prompt/chat-bot.txt` 确认规则段存在

## 2. 窗口组装（纯函数）

- [x] 2.1 新增窗口参数与结果值对象（消息列表、参数字节上限/轮数上限/保底、被裁边界、环境说明占位），验证方式：无 Spring 依赖，可直接 `new` 出来
- [x] 2.2 实现按 `user` 行切分轮次、从新到旧累加 UTF-8 字节、达到上限停止、至少保留 1 轮，验证方式：单测覆盖"无历史返回空窗口"与"只返回整轮"
- [x] 2.3 实现跳过 `role=tool` 行与带 `tool_calls` 的 ai 行，验证方式：单测断言含工具行的输入产出的窗口里不含任何 tool 消息
- [x] 2.4 编写窗口组装单测：截断点落在轮中间（整轮丢弃、首条为 user）、字节先触发、轮数先触发、单轮超上限保底保留、跳过工具行，验证方式：`mvn -Dtest=WindowAssemblerTest test` 全绿
- [x] 2.5 实现环境说明文本生成（当前时间 + 时区 + 界面语言 + 客户端），并追加到窗口最后一条 user 消息末尾，验证方式：单测断言输出顺序为"问题 → 参考资料 → 环境说明"，且原始窗口对象未被修改

## 3. 窗口快照缓存

- [x] 3.1 实现快照编解码：值格式为 `20 位定宽版本 + '\n' + JSON{参数指纹, validUntil, messages}`，验证方式：单测对 0 / 1 / 长整型版本号往返编解码一致
- [x] 3.2 实现读取与三元组校验（版本、参数指纹、未过期），未命中返回空且不抛异常，验证方式：单测覆盖四条分支
- [x] 3.3 实现 Lua 写入（已存版本大于待写版本时放弃），验证方式：单测先写入高版本、再写低版本，断言内容仍为高版本
- [ ] 3.4 命中、未命中、写入失败三个计数接入 Prometheus，验证方式：`/actuator/prometheus` 输出中出现对应指标名
- [x] 3.5 编写缓存单测，验证方式：`mvn -Dtest=WindowSnapshotCacheTest test` 全绿（Redis 不可用时该测试跳过并打印提示）

## 4. 轮末落库

- [x] 4.1 `persist/mapper/ChatMessageMapper` 增加"按会话取最近 N 条消息（seq 倒序）"，验证方式：单测/手写 SQL 对本地库查出结果按 seq 倒序且不含其他会话
- [x] 4.2 `ChatSessionMapper` 增加轮开始语句（`UPDATE ... RETURNING completed_turn, next_turn_seq - 1`，同时更新时间戳与元数据）与轮末 `completed_turn + 1`，验证方式：连续调用两次，断言返回的轮号递增且 `completed_turn` 只加 1
- [x] 4.3 `CompressibleChatMemory.toEvent()` 增加 `tool_calls` 序列化（id / name / arguments），验证方式：单测断言带工具请求的 `AiMessage` 产出的载荷里 `tool_calls` 非空
- [x] 4.4 新增轮末 flush：把本轮缓冲中的 ai 与 tool 消息一次性写入，成功轮才推进 `completed_turn`，验证方式：单测断言失败轮调用 flush 后 `chat_message` 无 ai 行、`completed_turn` 不变
- [x] 4.5 删除 `CompressibleChatMemory` 里的分布式锁与"读 Redis 全量 → append → 按下标分配 seq"流程，序号改为 `epochMilli * 1000 + 轮内下标`，验证方式：代码中不再存在 `acquireLock`/`releaseLock`，且单测断言同轮内序号递增
- [ ] 4.6 编写落库单测，验证方式：`mvn -Dtest=TurnPersistTest test` 全绿（含重复提交只写一次）

## 5. 会话元数据

- [x] 5.1 实现 `User-Agent` 解析（操作系统、浏览器、是否移动端），验证方式：表驱动单测覆盖 Chrome/Edge/Safari/微信内置浏览器/空 UA
- [x] 5.2 实现从 `Accept-Language` 取主语言并回退 `zh-CN`，验证方式：单测覆盖 `zh-CN,zh;q=0.9` 与空值
- [x] 5.3 轮开始语句带上三项元数据，验证方式：连续两轮传不同 `timezone`，断言 `chat_session` 中为最新值
- [x] 5.4 时区缺失时回退 `Asia/Shanghai` 并记日志，验证方式：不带 `timezone` 调接口（由用户启动后验证），日志出现回退提示且请求成功

## 6. 接入与清理

- [x] 6.1 `ai/AiChatService` 的 `chatMemoryProvider` 收敛为注入窗口组装与快照缓存，不再传入 11 个构造参数，验证方式：编译通过且构造参数不超过 4 个
- [x] 6.2 从 `.tools(...)` 中移除 `TimeTool`，验证方式：启动日志中工具清单不再包含 `TimeTool`（由用户启动后确认），工具调用的系统提示词里"查时间"相关表述同步删除
- [x] 6.3 `AiChatController` 的 `/chat` 与 `/streamChat` 加入"轮开始 / 轮末 flush"的 `try/finally`，验证方式：单测或本地调用后 `chat_message` 中该轮 user 与 ai 都在，异常分支也能落库已生成的 ai 文本
- [x] 6.4 增加窗口组装日志与指标（版本、字节数、轮数、是否命中缓存、被裁掉的轮数），验证方式：一轮对话的日志中出现形如 `window assembled version=3 bytes=41230 turns=9 hit=true` 的一行
- [x] 6.5 更新 `docs/会话持久化设计.md` 到 v1.3：修订 §5.1（插入口上移）、§8（Redis 故障降级为"照常回答"）、§7.3（增加版本与参数校验），并在变更记录表加一行，验证方式：文档版本号与变更记录一致，且三处表述与新行为一致

## 7. 集成验证（需用户启动后执行）

- [x] 7.1 同一会话连续 3 轮问答，验证方式：`chat_message` 中 6 行（无工具调用时；含工具调用另有 ai(tool_calls) 与 tool 行）、`completed_turn=3`，第二轮与第三轮日志显示 `hit=true`
- [ ] 7.2 把缓存 TTL 临时改为 2 秒，隔 5 秒后继续提问，验证方式：该轮日志 `hit=false` 但回答能引用到此前轮次内容
- [ ] 7.3 停掉 Redis 容器后提问，验证方式：接口正常流式返回，日志记录缓存故障，回答内容与 Redis 正常时一致
- [ ] 7.4 提问后立即取消（关闭前端连接），验证方式：该轮无 ai 行、`completed_turn` 不变，下一轮窗口不含该提问
- [ ] 7.5 回归 `/multiAgentChat`，验证方式：该入口已接新记忆（与 `/chat` 共用同一 memoryId），能正常返回且不影响 `/streamChat` 的窗口状态
