# Proposal

## Why

上一轮把业务背景换成了客服，但工具层全是"基础设施"：知识库检索、用户档案、发邮件、联网搜索——**没有一个能碰业务数据**。结果是客服遇到"我的订单怎么样了"只能回答"请你去订单页看"，遇到报修只能说"请你去提交申请"。

这一轮补上业务工具，让模块第一次能**查业务数据、办业务动作**。同时把档案卡的 `kind` 从求职域换成客服偏好域，否则模型会把"会员等级""称呼偏好"这种信息归到"职业/技术栈"里，写进去也被白名单拒。

上游业务数据由主系统提供，本模块只做**适配层**：不自己建业务表，不改上游数据模型。

## What Changes

- 新增上游业务网关（`BusinessGateway`）：接口优先，本轮提供 `MockBusinessGateway` 实现，上游就绪时只换实现类，工具签名与提示词不动。
- 新增 5 个业务工具：
  - `listMyOrders(days, limit)`：列出**当前用户**最近若干天的订单摘要（订单号、商品、日期、金额、状态），用于把"上周买的那个加湿器"识别成具体订单号；
  - `getOrder(orderId)`：按订单号取详情（状态 + 商品 + 物流摘要）；
  - `queryProduct(keyword, category)`：查商品价格、库存、规格，字段白名单；
  - `createTicket(orderId?, description, contact, priority)`：创建工单，归属当前用户；`contact` 为回访联系方式（必填，回复中脱敏显示）；`priority=URGENT` 即转人工（不单开 `escalateToHuman`）；
  - `queryTicket(ticketNo)`：查询本人工单状态。
- 业务工具统一失败语义：`超时 / 无权限 / 查不到 / 上游异常` 四类分别回填不同提示，禁止笼统返回"查询失败"。
- **BREAKING** 修改主 spec `chat/customer-service` 三条需求：售后诉求从"如实说明无法受理"改为"必须建单"；进度询问从"索取单号并引导查看"改为"查询并返回真实状态"；"禁止生成工单号"改为"工单号必须来自工具返回"。
- 用户档案 `kind` 白名单换域为客服偏好维度：称呼 / 答复风格 / 沟通偏好 / 忌讳 / 语言用词；同步四处硬编码（配置、代码默认值、`@Tool` 描述、两处 `@P`）。
- 清空本地 `user_profile` 里的旧域数据（职业 / 岗位目标 / 技术栈，共 3 条），避免换域后仍被注入提示词。
- 新增工具调用指标：工具名、耗时、成败，暴露到已有 `/actuator/prometheus`。

## Capabilities

### New Capabilities

- `chat/business-tools`: 上游业务数据的只读查询与工单受理——订单列表与详情、商品查询、建单与查单；归属校验、字段白名单、失败语义、建单前确认。

### Modified Capabilities

- `chat/customer-service`: 售后受理与进度查询的行为反转（从"只能引导"改为"必须查/必须建单"），以及工单号来源约束的语义变更。
- `chat/user-profile`: `kind` 白名单取值改为客服偏好维度（称呼 / 答复风格 / 沟通偏好 / 忌讳 / 语言用词），机制不变。

## Impact

### 代码

| 文件 | 影响 |
| :--- | :--- |
| `tool/BusinessTool.java`（新建） | 5 个 `@Tool` 方法，注入网关 |
| `business/BusinessGateway.java`（新建） | 上游契约接口：`listOrders` / `getOrder` / `queryProduct` / `createTicket` / `queryTicket` |
| `business/MockBusinessGateway.java`（新建） | 固定样例数据实现，便于跑通链路与单测 |
| `business/model/*`（新建） | 订单摘要 / 订单详情 / 商品 / 工单 的返回记录类型 |
| `ai/AiChatService.java:101` | `.tools(...)` 增加 `businessTool` |
| `Monitor/ToolMetricsCollector.java`（新建） | 工具调用计数与耗时；在工具执行处埋点 |
| `resources/system-prompt/chat-bot.txt` | 加"事实以工具为准""建单前确认""工单号只能引用工具返回"三组规则 |
| `application.yml:134-145` | `kind-whitelist` / `kind-aliases` 换域 |
| `config/MemoryProperties.java:51`、`:111` | 代码默认白名单与默认别名同步换域 |
| `tool/ProfileTool.java:32`、`:36`、`:60` | `@Tool` 描述与两处 `@P` 取值列表同步换域 |
| `src/test/.../ProfileServiceTest.java` | 约 7 处断言用旧 `kind`（如 `"职业"`），需改为新域取值 |

### 数据

- 不新增业务表（业务数据在上游）。
- `TRUNCATE user_profile`：清空 3 条旧域档案（`职业` / `岗位目标` / `技术栈` 各 1 条）。

### 外部依赖

- 上游需提供：按用户列订单（带天数与条数上限）、订单详情、商品查询、建单、查单五个能力；归属校验由上游按调用方身份完成。
- 本轮无真实上游，用 `MockBusinessGateway` 验证链路。

## Out of scope

1. **退款 / 改地址 / 取消订单**：动钱与不可逆操作，需要认证、幂等键、二次确认、审计四件套，本轮不做——通过"建单转人工"消化。
2. **计算判定类工具**（保修剩余期、无理由退货资格、退款金额预估、运费计算）：价值高但依赖上游字段协定，留下一轮。
3. **意图分类器**：本轮工具从 1 个业务工具增加到 5 个，先靠提示词分流；等工具指标测出误路由率再做。
4. **前端卡片渲染**：工具返回结构化 JSON，但本轮仍由模型转纯文本回答。
5. **真实上游接入**：只交付契约与 Mock 实现。
6. **独立只读数据库账号**：若将来改为直连上游库，才需要单独设计；本轮是接口形态。
