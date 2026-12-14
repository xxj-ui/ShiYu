# 拾语 ShiYu（智能客服 Agent）

## 项目简介

基于 Java + Spring Boot + LangChain4j 构建的智能客服 Agent。业务定位是把用户的问题转成可执行的下一步：能依据知识库回答的答准，答不了或需要受理的如实说明并给出提交路径与人工渠道。

工程重点不在「多接几个工具」，而在**一套可验证的对话基础设施**：数据库为唯一真相的短期记忆与快照缓存、按轮边界落库的持久化、带 rerank 与三级降级的检索链路、MCP 双向（既消费外部工具也对外暴露自身能力）、以及 Prometheus/Grafana 可观测。

> 包名 `com.shanyangcode.infintechatagent` 与 artifactId `InfinteChat-Agent` 是八股时代的遗留命名，保留以维持 git 历史连续性与依赖坐标稳定；对外名称统一为「拾语」。

## 快速开始

```bash
# 1) 密钥：至少填 DB_PASSWORD / PG_PASSWORD / PGVECTOR_PASSWORD / AI_MODEL_API_KEY
cp .env.example .env
#    DB_PASSWORD 与 PG_PASSWORD 必须相同（同一个 PG 实例：一个给应用连、一个给容器初始化）

# 2) 中间件：PG+pgvector 54328 / Redis 6379 / Prometheus 9090 / Grafana 3000
docker compose up -d

# 3) 建库：业务库的表由启动时 db/schema.sql 自动建；dp 是向量库
docker exec -it bytecoach-pg psql -U root -c 'create database bytecoach'
docker exec -it bytecoach-pg psql -U root -c 'create database dp'
docker exec -it bytecoach-pg psql -U root -d dp -c 'create extension if not exists vector'

# 4) 后端：http://localhost:10010/api
./mvnw spring-boot:run

# 5) 前端：http://localhost:5173（已配置代理到 10010）
cd front && npm install && npm run dev
```

知识库放在仓库根目录的 `docs-kb/`（`rag.docs-path` 是相对路径），只认 `.md` / `.txt`、UTF-8。首次启动全量建索引，之后每 5 分钟按文件哈希增量。

三个容易踩的坑：

- 用 `java -jar` 启动时必须自己加 `-Dfile.encoding=UTF-8`。JDK 17 在中文 Windows 上默认 GBK，流式正文与工具参数里的中文都会乱码（`mvn spring-boot:run` 已在 `pom.xml` 里锁好）。
- `docker compose` 在 `PG_PASSWORD` / `GRAFANA_PASSWORD` 缺失时直接报错退出，这是故意的——不给默认口令。
- 首次启动要先等索引建完再提问，否则检索阶段是空的。

## 能力边界（重要）

**能答、能给路径，不能受理**：

- 不能创建工单、不能查询工单进度、不能转接人工系统；
- 遇到售后诉求，按提示词的硬约束如实说明「对话内无法直接受理」，并给出提交路径（我的订单 → 申请售后）与人工渠道；
- 绝不声称已受理、绝不生成任何工单编号。

工单能力的设计见 `openspec/changes/archive/2026-12-13-add-customer-service-agent/` 与 `openspec/changes/add-business-tools/`。

**身份不由本模块负责**：本服务作为主系统的一个模块被调用，`userId` / `sessionId` 由主系统传入并视为可信；本仓库不做登录、token 与鉴权。

## 核心技术栈

| 维度 | 选型 | 版本 | 说明 |
| :--- | :--- | :--- | :--- |
| 核心框架 | Spring Boot | 3.5.9 | 依赖注入、自动配置、SSE 输出 |
| 开发环境 | JDK | 17 | Maven 构建，端口 10010，context-path `/api` |
| 大模型框架 | LangChain4j | 1.1.0 | AiServices 声明式装配；MCP 客户端 `langchain4j-mcp 1.1.0-beta7` |
| 对话模型 | DeepSeek | `deepseek-flash` | OpenAI 兼容协议，`@Primary` 覆盖 qwen；流式关思考链 |
| 嵌入模型 | BGE small zh v1.5 | 本地 ONNX | 512 维，无 API 成本，与 `dp_embedding` 表结构绑定 |
| 重排模型 | qwen3-rerank | 云端 DashScope | 精排 Top3；失败时三级降级为向量序 |
| 向量库 | pgvector | `pgvector/pgvector:pg17` | 库 `dp`，表 `dp_embedding`（启动时自动建） |
| 业务库 | PostgreSQL | 同实例 | 库 `bytecoach`：`chat_session` / `chat_message` / `user_profile` |
| 缓存 | Redis | 7-alpine | 仅作用户窗口快照（派生视图，可随时丢弃） |
| 工具协议 | MCP | Spring AI 1.0.0 | 客户端消费智谱 web_search；服务端默认 SSE 端点对外暴露 `retrieve` |
| 可观测 | Prometheus + Grafana | latest + 11.6.0 | 模型与检索指标经 `/api/actuator/prometheus` 暴露 |
| 前端 | React + Vite | — | `front/`，走 SSE 消费 `/api/streamChat` |

## 核心实现

### 1. 工具化 RAG（检索不再是自动注入）

`AiServices` **不挂** `contentRetriever`——那会导致「自动检索 + 工具调用」对同一句话检索两次。检索改为模型自主调用 `RagTool.retrieve`，提示词第一条即「工具先于回答」。链路：QueryPreprocessor → 向量粗排（10 条 / minScore 0.70）→ qwen3-rerank 精排（Top3）→ 三级降级。

### 2. 数据库为唯一真相的短期记忆

`WindowChatMemory` 按 `userId:sessionId` 组装窗口：已完成轮的原文来自 PostgreSQL，本轮消息先进内存缓冲，轮末由 `ChatTurnService.finish` 一个事务落库并推进 `completed_turn`。Redis 只存窗口快照（带版本号校验），命中失败即回源数据库。

### 3. 长期记忆：档案卡与会话提要

- 档案卡 `user_profile`：**只由工具写入**，按 `kind` 归并覆盖、带 `revision`，注入系统提示词时受 300 字 / 12 条预算约束；
- 会话提要 `chat_session.summary`：定时任务在会话空闲或达到轮数阈值时生成，结构化 JSON 校验后才落库。

### 4. 工具调用与 MCP 双向

- 本地工具：`retrieve`（双注解，同时是 LangChain4j 工具与 Spring AI MCP 工具）、`sendEmail`、`saveProfile` / `deleteProfile` / `listProfile`；
- 外部工具：智谱 `web_search` MCP（SSE），只放行 `webSearchPro` / `webSearchGlobal`；
- 对外能力：`McpServerConfig` 把只读的 `retrieve` 暴露给外部 MCP 客户端，写入类工具不对外；
- 单轮工具调用上限 8 次（`maxSequentialToolsInvocations`）。

### 5. 可观测

模型调用与检索链路均有埋点（`AiModelMetricsCollector` / `RagMetricsCollector`），Prometheus 采集，Grafana 展示。**工具维度目前只有日志，没有指标**，属已知缺口。

### 6. 流式输出

`/api/streamChat` 返回 `text/event-stream`；流式与工具调用共存，工具执行时通过 `TurnBoundTools` 把轮上下文绑定到执行线程，保证工具拿得到 `userId` / `sessionId` / 本轮序号。

## 接口

| 方法 | 路径 | 说明 |
| :--- | :--- | :--- |
| POST | `/api/chat` | 同步问答，返回纯文本 |
| POST | `/api/streamChat` | SSE 流式问答（前端走这条） |
| POST | `/api/multiAgentChat` | 多 Agent 编排入口 |
| GET | `/api/history/sessions?userId=&limit=` | 会话列表（轮数、最后活跃时间、是否有提要） |
| GET | `/api/history/messages?userId=&sessionId=&beforeSeq=&limit=` | 某会话的历史消息，滚动分页 |
| GET | `/api/history/search?userId=&q=&limit=` | 历史提问关键词搜索 |
| GET | `/api/profile?userId=` | 用户档案卡只读（写入只走工具，保证来源可回溯） |
| GET | `/api/actuator/health`、`/api/actuator/prometheus` | 健康检查与指标 |

## 测试与 CI

```bash
./mvnw test                    # 单元测试 119 条，不需要中间件
./mvnw test -DexcludedGroups=  # 连集成测试一起跑，需要 PG + Redis + .env
```

- 集成测试 10 条标了 `@Tag("integration")`，覆盖摘要领取/写回、轮号分配、提示词注入、流式下的工具上下文等**必须在真库上才能验**的行为。
- CI：`.github/workflows/ci.yml`，push / PR 到 `main` 时跑 `mvn -B -ntp -DexcludedGroups=integration package`，上传 surefire 报告与产物。
- 本地门禁：`.githooks/pre-push` 在 push 前跑一遍单测（`git config core.hooksPath .githooks` 启用，`--no-verify` 可绕过）。

## 已知边界与缺口

| 项 | 现状 |
| :--- | :--- |
| 工单 / 认证 | 未实现，下一轮 |
| 输入输出护栏 | **不存在**：没有 guardrail 实现，接口上无 `@InputGuardrails`；当前安全约束靠提示词 |
| 切块器 | `RecursiveDocumentSplitter(800, 200)` 在含长表格的文本上会因 overlap 叠加产出超限块，已知未修 |
| 工具指标 | 无 Prometheus 维度，仅 `log.info` |
| RAG 评测 | 无标注集，只有命中/未命中计数 |

## 文档导航

统一索引见 [docs/README.md](docs/README.md)：

- [客服模块设计](docs/design/客服模块设计.md)（v1.0，现行业务背景，改话术/语料前必读）
- [技术架构图](docs/design/技术架构图.md)（v3.0）· [会话持久化设计](docs/design/会话持久化设计.md)
- [RAG 优化总结](docs/design/RAG优化总结.md) · [RAG 功能检查清单](docs/RAG功能检查清单.md)
- [优化路线](docs/下一步.md)

## License

暂无。计划功能稳定后补 MIT 或 Apache-2.0；在此之前保留所有权利。
