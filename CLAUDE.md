# 拾语（ShiYu）—— 智能客服 Agent

拾语是一个基于 Spring Boot 3.5.9 / JDK 17 / LangChain4j 1.1.0 的智能客服 Agent：能依据私有知识库回答产品与政策问题，对无法直接受理的售后诉求如实说明并给出提交路径与人工渠道。核心链路：工具化 RAG 检索（PostgreSQL + pgvector，本地 BGE 512 维嵌入 + qwen3-rerank 精排）、以数据库为唯一真相的短期记忆与会话提要/用户档案卡、Function Calling 与 MCP 双向（既消费智谱搜索也对外暴露检索）、Prometheus + Grafana 可观测。

**当前能力边界**：本轮只完成业务背景切换，**没有**工单、订单能力，也没有输入输出护栏；提示词硬约束「不声称已受理、不生成工单号」。下一轮只做 `ticket`。

**身份边界（重要）**：本服务是主系统的一个模块，`userId` / `sessionId` **由主系统在调用时传入**，本模块不做登录、不签发 token、不做身份校验；请求体里的 `userId` 视为可信输入。要动身份相关逻辑，先与上游约定契约，不要在本仓库自行加认证层。

工程约定：包根 `com.shanyangcode.infintechatagent` 与 artifactId 是历史命名，保持不变；服务端口 10010，Maven 构建，前端在 `front/`（React + Vite）。项目文档统一放在 `docs/`，变更规格放在 `openspec/`。

## 协作约定

- 如果我没有让你重启，在每一次改好代码后不要自己启动项目，由我自行启动。
- 中文回答；动手前先说清思路与取舍，确认后再改代码。

## 编码原则

### 1. 编码前思考

不要假设，不要隐藏困惑，呈现权衡。不要默默选择一种解释然后执行。

- **明确说明假设** —— 如果不确定，询问而不是猜测。
- **呈现多种解释** —— 当存在歧义时，不要默默选择。
- **适时提出异议** —— 如果存在更简单的方法，说出来。
- **困惑时停下来** —— 指出不清楚的地方并要求澄清。

### 2. 简洁优先

用最少的代码解决问题，不要过度推测。对抗过度工程的倾向：

- 不要添加要求之外的功能。
- 不要为一次性代码创建抽象。
- 不要添加未要求的"灵活性"或"可配置性"。
- 不要为不可能发生的场景做错误处理。
- 如果 200 行代码可以写成 50 行，重写它。

检验标准：资深工程师会觉得这过于复杂吗？如果是，简化。

### 3. 精准修改

只碰必须碰的，只清理自己造成的混乱。

编辑现有代码时：

- 不要"改进"相邻的代码、注释或格式。
- 不要重构没坏的东西。
- 匹配现有风格，即使你更倾向于不同的写法。
- 如果注意到无关的死代码，提一下 —— 不要删除它。

当你的改动产生孤儿代码时：

- 删除因你的改动而变得无用的导入 / 变量 / 函数。
- 不要删除预先存在的死代码，除非被要求。

检验标准：每一行修改都应该能直接追溯到用户的请求。

### 4. 目标驱动执行

定义成功标准，循环验证直到达成。将指令式任务转化为可验证的目标：

| 不要这样做 | 转化为 |
| :--- | :--- |
| 添加验证 | 为无效输入编写测试，然后让它们通过 |
| 修复 bug | 编写重现 bug 的测试，然后让它通过 |
| 重构 X | 确保重构前后测试都能通过 |

对于多步骤任务，先说明一个简短的计划：

```
1. [步骤] → 验证: [检查]
2. [步骤] → 验证: [检查]
3. [步骤] → 验证: [检查]
```

强有力的成功标准让你能够独立循环执行；弱标准（"让它工作"）需要不断澄清。

## 设计文档索引（按需读取）

以下文档**只在当前任务涉及对应业务模块时才打开**，不要预读、不要整篇加载；读的时候也只取与改动相关的章节。完整清单见 [docs/README.md](docs/README.md)。

> 目录约定：`docs/design/` 放设计层面的文档（架构图、各模块设计、实现过但已废弃的设计说明）；`docs/` 根目录只留索引、路线、检查清单、复习资料这类工作文档。

| 业务模块 | 什么时候读 | 文档 |
| :--- | :--- | :--- |
| **客服业务背景** | 改话术、语料、能力边界、验收口径前 | [docs/design/客服模块设计.md](docs/design/客服模块设计.md)（v1.0） |
| 系统全貌 / 分层与链路 | 改架构、回答"系统怎么跑"、跨模块改动前 | [docs/design/技术架构图.md](docs/design/技术架构图.md) |
| 会话持久化（`persist/`） | 动表结构、写入链路、`/history` 接口、业务库与向量库拆分 | [docs/design/会话持久化设计.md](docs/design/会话持久化设计.md) |
| 短期记忆 / 窗口裁剪（`memory/`） | 动窗口策略、字节/轮数上限、快照缓存 | 现行 spec：[openspec/specs/chat/short-term-memory/spec.md](openspec/specs/chat/short-term-memory/spec.md) · 归档变更：[design.md](openspec/changes/archive/2026-12-13-add-short-term-memory/design.md) · [tasks.md](openspec/changes/archive/2026-12-13-add-short-term-memory/tasks.md) |
| 长期记忆 / 用户画像 | 动会话摘要沉淀、用户画像抽取与召回 | [openspec/changes/archive/2026-12-13-add-long-term-memory/design.md](openspec/changes/archive/2026-12-13-add-long-term-memory/design.md) · [proposal.md](openspec/changes/archive/2026-12-13-add-long-term-memory/proposal.md) · [tasks.md](openspec/changes/archive/2026-12-13-add-long-term-memory/tasks.md) · [spec: session-summary](openspec/changes/archive/2026-12-13-add-long-term-memory/specs/chat/session-summary/spec.md) · [spec: user-profile](openspec/changes/archive/2026-12-13-add-long-term-memory/specs/chat/user-profile/spec.md) |
| RAG 检索链路（`rag/`） | 动切块、查询预处理、rerank、增量索引、文档自动加载 | [docs/design/RAG优化总结.md](docs/design/RAG优化总结.md) |
| RAG 联调排查 | 排查启动 / 加载 / 重载 / 检索各阶段日志 | [docs/RAG功能检查清单.md](docs/RAG功能检查清单.md) |
| 迭代优先级 | 决定下一步做什么、评估投入产出 | [docs/下一步.md](docs/下一步.md) |
| 已废弃的旧压缩机制（v1.2 及之前） | 仅用于对照历史实现，**新设计以上面短期/长期记忆为准** | [docs/design/MEMORY_COMPRESSION_README.md](docs/design/MEMORY_COMPRESSION_README.md) · [docs/测试压缩功能.md](docs/测试压缩功能.md) |
| OpenSpec 变更规范 | 走 spec-driven 流程（proposal → design → tasks）时 | [openspec/config.yaml](openspec/config.yaml) |

**事实源优先级**：本文件（协作约定）> `docs/` 设计文档 > `openspec/specs`。要改行为，先改 `docs/` 设计文档，再让 spec 引用对应章节。