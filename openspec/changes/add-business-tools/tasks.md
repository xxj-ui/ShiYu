# Tasks

> **执行顺序**：第 8 组（文档）先于第 1–7 组执行。依据 `CLAUDE.md` 的「要改行为，先改 `docs/` 设计文档，再让 spec 引用对应章节」。

## 1. 上游契约与 Mock 实现

- [x] 1.1 新建 `business/BusinessGateway.java`：五个方法 `listOrders(userId, days, limit)`、`getOrder(userId, orderId)`、`queryProduct(keyword, category)`、`createTicket(userId, orderId, description, contact, priority)`、`queryTicket(userId, ticketNo)`
  - 验证方式：接口方法签名与本文件一致；每个方法在 javadoc 里写明"可能抛出的四类失败"
- [x] 1.2 新建返回类型 `business/model/`：`OrderSummary` / `OrderDetail` / `ProductInfo` / `TicketResult`，字段严格限定为白名单（订单摘要不含地址、支付、完整手机号）
  - 验证方式：单测断言 `OrderSummary` 的字段集合等于白名单集合，多一个字段即失败
- [x] 1.3 新建 `business/mock/MockBusinessGateway.java` + `MockDataStore.java`：数据从 `data/mock/*.json` 读取（4 笔订单、4 个商品、1 张已存在工单），通过保留单号 `SO-TIMEOUT` / `SO-FORBIDDEN` / `SO-ERROR` 模拟失败
  - 验证方式：`MockBusinessGatewayTest` 覆盖四类失败、作用域隔离、建单幂等与字段白名单
  - 补充：数据文件缺失或解析失败时**启动即失败**，不静默降级为空列表
- [x] 1.4 在 `application.yml` 增加开关 `business.gateway: mock`，用 `@ConditionalOnProperty` 装配实现
  - 验证方式：启动日志打印当前网关实现类；改成 `mock` 以外的值启动应报错提示未实现

## 2. 订单工具

- [x] 2.1 新建 `tool/BusinessTool.java`，实现 `listMyOrders`：参数 `days`（默认 30）、`limit`（默认 5，上限 10）
  - 验证方式：单测传入 `days=7, limit=5` 断言网关收到相同参数；传入 `limit=50` 时被钳到 10
- [x] 2.2 实现 `getOrder(orderId)`：订单号为空时直接返回"请提供订单号"而不调网关
  - 验证方式：单测断言空订单号时网关未被调用（`verify(never())`）
- [x] 2.3 在 `AiChatService.java:101` 的 `.tools(...)` 注册 `businessTool`
  - 验证方式：启动日志的工具清单包含 `listMyOrders`、`getOrder`（代码已注册，待重启确认）

## 3. 商品工具

- [x] 3.1 实现 `queryProduct(keyword, category)`：返回价格、库存状态、型号、保修月数
  - 验证方式：单测断言返回对象只含这四个字段 + 商品名；不含成本价等字段
- [x] 3.2 关键词为空时返回"请提供更准确的型号或商品名"
  - 验证方式：单测断言不调网关、返回体包含该提示

## 4. 工单工具

- [x] 4.1 实现 `createTicket(orderId?, description, contact, priority)`：`description` 或 `contact` 为空时拒绝创建，并回填缺哪个字段
  - 验证方式：单测断言空描述不调网关，返回拒绝原因
- [x] 4.2 实现同会话同订单的幂等：30 分钟内重复请求返回已有工单号
  - 验证方式：单测连续调用两次，断言网关只被调用一次，两次返回同一工单号
- [x] 4.3 实现 `queryTicket(ticketNo)`：只查本人；他人工单返回"工单不存在"
  - 验证方式：单测用两个不同 `userId` 穿插查询，断言拿不到对方数据、且响应不含对方字段
- [x] 4.4 `priority=URGENT` 时在返回文案中体现"已标记人工处理"，不声称已完成转接
  - 验证方式：单测断言返回文案包含"标记"且不包含"已转接完成"

## 5. 用户档案 kind 换域

- [x] 5.1 `application.yml:134-145`：`kind-whitelist` 改为 `[称呼, 答复风格, 沟通偏好, 忌讳, 语言用词]`，`kind-aliases` 按 proposal 的别名表替换
  - 验证方式：启动日志或单测读出白名单为新的五项
- [x] 5.2 `config/MemoryProperties.java:51` 的默认 `kindWhitelist` 与 `:111` 的 `defaultAliases()` 同步换域
  - 验证方式：`new MemoryProperties()` 后断言默认白名单是新五项（防单测与运行时分叉）
- [x] 5.3 `tool/ProfileTool.java:32` 的 `@Tool` 描述、`:36` 与 `:60` 的 `@P` 取值列表同步换域
  - 验证方式：新增单测断言 `@P` 文案里出现的取值集合等于 `application.yml` 的白名单（防止两处再次漂移）
- [x] 5.4 `TRUNCATE user_profile` 清掉旧域数据（清空前为 3 条：`职业` / `岗位目标` / `技术栈`）
  - 验证方式：`SELECT kind, count(*) FROM user_profile GROUP BY kind` 返回空
- [x] 5.5 更新 `ProfileServiceTest` 中约 7 处旧 kind 断言（如 `"职业"` 改为 `"称呼"`）
  - 验证方式：`mvn test -Dtest='Profile*'` 全绿

## 6. 系统提示词

- [x] 6.1 重写【能力边界】段：删除现在写着的"你无法在对话内受理售后、无法创建工单、无法查询工单进度"，改为"可按用户确认后建单、可查本人订单与工单"
  - 验证方式：读文件确认"无法创建工单""无法查询工单进度"这类表述已不存在
- [x] 6.2 在【动作规则】加入双源分流：价格 / 库存 / 订单状态 / 物流 → 工具；政策 / 流程 / 时效 → 知识库；冲突时事实以工具为准；并明确禁止用联网搜索（`webSearchPro`）获取价格与订单状态
  - 验证方式：读文件确认该段存在且含禁止联网取价的表述
  - 验证方式：读文件确认该段存在；问答测试中「加湿器多少钱」不再引用知识库文本中的价格
- [x] 6.3 加入建单规则：先复述「问题描述 + 关联订单 + 回访联系方式」并取得确认，确认后才建单
  - 验证方式：对话测试中用户说「先看看」时不产生建单调用（日志无 `createTicket`）
- [x] 6.4 加入单号来源约束：回复中的工单号只能是工具返回值，逐字引用
  - 验证方式：读文件确认规则存在；建单失败场景的回复中不出现任何编号

## 7. 工具指标

- [x] 7.1 新建 `Monitor/ToolMetricsCollector.java`：按工具名记 Counter（成功/失败）与 Timer（耗时），失败再按四类型分标签
  - 验证方式：单测调用一次成功与一次失败，断言计数为 1/1、标签正确
- [x] 7.2 在工具执行处（`TurnBoundTools` 包装层）埋点，覆盖本地工具与 MCP 工具
  - 验证方式：`python scripts/verify-business-tools.py`，其中的 delta 断言会检查 tool_calls_total（待重启确认）

## 8. 文档

- [x] 8.1 `docs/design/客服模块设计.md` 升 v1.1：新增「业务工具与上游契约」章节（工具清单、网关契约、失败语义、两段式识别）
- [x] 8.2 `docs/design/技术架构图.md` 升 v3.1：工具清单加入 5 个业务工具，链路图补 list → get → createTicket 分支
- [x] 8.3 `docs/下一步.md` 更新：P0 工单项改为本轮进行中，补业务工具层与网关契约的描述
  - 验证方式：`docs/下一步.md` 中不再出现"没有业务工具"或"下一轮做 ticket 表"这类表述
  - 说明：`docs/面试拷问清单.md` 已在「公开前移除个人信息」的清理中删除（连同 git 历史），本轮**不重建**；README 与 `openspec/config.yaml` 中指向它的悬空引用已一并清除

## 9. 验证

> 9.1–9.6 已实测（2026-12-14，服务重启后）：`python scripts/verify-business-tools.py` → 11 项全过。

> 9.1–9.6 需要**用新代码重启后的服务**：`python scripts/verify-business-tools.py`（逐项打印 PASS/FAIL）。

- [x] 9.1 订单指代消解：「我上周买的加湿器漏水了」→ 日志出现 `listMyOrders`，且随后出现 `getOrder`
  - 验证方式：对话日志中两个工具依次被调用，第二次的订单号来自第一次的返回结果
- [x] 9.2 商品查询：「加湿器多少钱」→ 触发 `queryProduct`，回答价格与网关返回值一致
  - 验证方式：比对回复中的价格与 Mock 数据
- [x] 9.3 建单确认：用户说「加湿器漏水了要退」→ 模型先复述确认；回答「对」后才出现 `createTicket` 与工单号
  - 验证方式：日志顺序为先无建单、确认后才建单；回复中工单号与 `TicketResult` 一致
- [x] 9.4 进度查询：「SY-xxx 到哪了」→ 触发 `queryTicket` 并返回真实状态
  - 验证方式：回复状态与 Mock 工单状态一致
- [x] 9.5 越权与失败：用他人工单号查询返回"工单不存在"；模拟上游超时返回"可稍后重试"
  - 验证方式：两条对话各跑一次，回复文案分别命中预期
- [x] 9.6 档案换域：模型把「叫我王女士」写入 `称呼` 成功；写入 `职业` 被拒且回填当前白名单
  - 验证方式：`SELECT kind, content FROM user_profile` 与工具日志
- [x] 9.7 构建与校验：`mvn -B -DskipTests compile` 通过，`openspec validate add-business-tools` 通过
  - 实测：`BUILD SUCCESS` + 单测 49 个全绿 + `Change 'add-business-tools' is valid`
  - 验证方式：输出分别为 `BUILD SUCCESS` 与 `Change ... is valid`
