# 拾语 ShiYu · 智能客服 Agent

<p>
  <img src="./assets/readme/hero.svg" width="100%" alt="拾语 ShiYu —— 智能客服 Agent：把产品与政策问题答准，把订单与工单交给工具，答不了就如实说明并给出人工路径">
</p>

基于 Java 17 + Spring Boot 3.5 + LangChain4j 1.1 的智能客服 Agent。它依据本地知识库回答产品与政策问题，用业务工具查订单、建售后工单；答不了的如实说明并给出人工渠道。工程重点是**一套可验证的对话基础设施**：工具化 RAG、意图路由与工具裁剪、以数据库为唯一真相的记忆、双向 MCP，以及 Prometheus 可观测。

<p>
  <img src="./assets/readme/frontend.png" width="100%" alt="拾语前端界面：纸感编辑风，左侧是按日期分组的会话列表，右侧是用户提问与带列表格式的 AI 回答">
</p>

<p align="center"><sub>前端界面 · React 18 + Vite 5，纸感编辑风，浅色默认 / 深色可切换</sub></p>

## 能做什么，不做什么

| 场景 | 它怎么处理 |
| :--- | :--- |
| 产品功能、退换政策、流程时效 | 先调用 `retrieve` 检索本地知识库，再按命中的片段作答 |
| 商品价格库存、订单与物流 | 调用业务工具 `queryProduct` / `listMyOrders` / `getOrder`（当前走 Mock 网关） |
| 售后受理（漏水、损坏、要退换） | 先凑齐问题描述、关联订单、回访方式，确认后调 `createTicket`；**工单号只能逐字引用工具返回值** |
| 工单进度 | 按工单号 `queryTicket`；查不到时不泄露是否存在 |
| 超出范围、金额争议、要求人工 | 如实说明对话内无法直接受理，给出提交路径与人工联系方式（联系方式脱敏） |

能力边界：

- **身份不由本模块负责**：`userId` / `sessionId` 由主系统在调用时传入并视为可信；本服务不做登录、token 与鉴权。
- **没有输入输出护栏**：`guardrail/` 目前为空，安全约束靠系统提示词与工具契约（见「已知边界」）。
- **业务数据不在本仓库**：订单、商品、工单属于上游主系统；`business/BusinessGateway` 只是适配契约，演示期使用 `data/mock` 下的 `MockBusinessGateway`，上游就绪后替换实现，工具签名与提示词不动。

## 一次对话里发生什么

<p>
  <img src="./assets/readme/architecture.svg" width="100%" alt="一次对话的四步链路：请求进入 → 意图路由 → 模型与工具 → 输出与留痕；下方支撑层为知识库检索、业务工具契约、记忆与画像、可观测指标">
</p>

**工具化 RAG**：`AiServices` 不挂 `contentRetriever`（否则自动检索和工具调用会把同一句话检索两次）。索引在启动时全量构建，之后每 5 分钟按文件哈希增量（整篇原子替换，清单版本 2 触发重建）；切块器 `SentenceAggregationSplitter(500,100,80)`。检索默认装配纯稠密路（pgvector `maxResults=3` / `minScore=0.70`，无 rerank）；关键词 bigram 倒排 + RRF 混合检索实现在 `rag/hybrid/`，评测与基线持平后按 design D1 未装配（见 `docs/design/RAG优化总结.md` §5/§6）。

**意图路由与工具裁剪**：FAQ（`resources/faq/faq.json`）精确命中直接返回，0 次模型调用；否则跑三路并发识别（意图 / 澄清 / 情绪，共享 2.5s deadline），命中候选后激活 `goods` / `order` / `ticket` skill，本轮只暴露通用工具 + `skill.tools`，并把 `SKILL.md` 追加进系统提示词。识别任何一路失败都降级回全量工具，不拦功能。

**数据库为唯一真相的记忆**：`WindowChatMemory` 按 `userId:sessionId` 从 PostgreSQL 重建整轮窗口（上限 40 轮 / 80 KB）；Redis 只存带版本号的窗口快照，命中失败即回源数据库；轮末由 `ChatTurnService` 一个事务落库并推进 `completed_turn`。

**长期记忆**：用户档案卡 `user_profile` 只由工具写入，按 `kind` 归并并带 `revision`，注入系统提示词时受 300 字 / 12 条预算约束；会话提要 `chat_session.summary` 由定时任务在会话空闲 30 分钟或累计 20 轮时生成，JSON 校验通过才落库。

**业务工具契约**：`listMyOrders` / `getOrder` / `queryProduct` / `createTicket` / `queryTicket` 五个工具统一走 `BusinessGateway`，四类失败语义（超时 / 无权限 / 查不到 / 上游异常）分别回填；建单前必须确认，同会话同订单 30 分钟幂等。

**MCP 双向**：服务端把只读的 `retrieve` 暴露给外部 MCP 客户端，写入类工具不对外；客户端侧消费智谱 `web_search`（只放行 `webSearchPro` / `webSearchGlobal`）**默认关闭**（`mcp.client.enabled=false`），需要联网检索时在 `application.yml` 打开。`sendEmail` 同样默认关闭（`features.email-tool.enabled=false`）。

**流式与可观测**：`/api/streamChat` 以 SSE 逐 token 返回，工具执行经 `TurnBoundTools` 绑定轮上下文。指标暴露在 `/api/actuator/prometheus`：`ai_model_*`、`rag_retrieval_*`、`tool_calls_total`、`tool_business_failures_total`、`intent_route_total`、`intent_recognition_seconds`、`intent_skill_activated_total`。

## 快速开始

需要 JDK 17、Docker，以及 Node.js（前端构建）。

```bash
# 1) 密钥：至少填 DB_PASSWORD / PG_PASSWORD / PGVECTOR_PASSWORD / AI_MODEL_API_KEY
cp .env.example .env
#    DB_PASSWORD 与 PG_PASSWORD 必须相同（同一个 PG 实例：一个给应用连、一个给容器初始化）

# 2) 中间件：PG+pgvector 54328 / Redis 6379 / Prometheus 9090 / Grafana 3000
docker compose up -d

# 3) 建库：业务库 bytecoach（表由启动时 db/schema.sql 自动建）+ 向量库 dp
docker exec -it bytecoach-pg psql -U root -c 'create database bytecoach'
docker exec -it bytecoach-pg psql -U root -c 'create database dp'
docker exec -it bytecoach-pg psql -U root -d dp -c 'create extension if not exists vector'

# 4) 后端：http://localhost:10010/api
./mvnw spring-boot:run

# 5) 前端：http://127.0.0.1:5173（/api 代理到 10010）
cd front && npm install && npm run dev
```

知识库放在 `src/main/resources/docs/`（`rag.docs-path` 指向它，相对仓库根目录）。只认 `.md` / `.txt`（UTF-8），递归扫描、跳过隐藏文件；首次启动全量建索引，之后每 5 分钟按文件哈希增量。`.rag-manifest.json` 记录文档哈希与向量 ID，随目录一起提交，避免重复入库。

两个随手可用的自检脚本（都需要服务已启动）：

```bash
python scripts/verify-business-tools.py   # 验证 5 个业务工具：建单确认、幂等、失败语义等
./scripts/test-observability.sh           # 检查 X-Request-ID、ai_model_* / rag_retrieval_* 指标，提示核对日志字段
```

几个容易踩的坑：

- 用 `java -jar` 启动时必须自己加 `-Dfile.encoding=UTF-8`。JDK 17 在中文 Windows 上默认 GBK，流式正文与工具参数里的中文都会乱码（`mvnw spring-boot:run` 已在 `pom.xml` 里锁好）。
- `docker compose` 在 `PG_PASSWORD` / `GRAFANA_PASSWORD` 缺失时直接报错退出，这是故意的——不给默认口令。
- 首次启动要等索引建完再提问，否则检索阶段是空的。
- 请从仓库根目录启动：`rag.docs-path` 与 `data/mock` 都是相对路径。
- 检索不再依赖 `DASHSCOPE_API_KEY`（qwen3-rerank 已于 2026-12-19 移除）。启动时 `RagManifest` 发现清单版本不一致会清旧向量并全量重建 17 篇语料。

## 技术栈

| 维度 | 选型 | 说明 |
| :--- | :--- | :--- |
| 运行环境 | JDK 17 · Spring Boot 3.5.9 | 端口 10010，context-path `/api` |
| Agent 框架 | LangChain4j 1.1.0 | `AiServices` 声明式装配；`langchain4j-mcp` 客户端 |
| 对话模型 | DeepSeek `deepseek-flash` | OpenAI 兼容协议，流式关闭思考链 |
| 嵌入模型 | BGE small zh v1.5（本地 ONNX） | 512 维，无 API 成本，与 `dp_embedding` 表绑定 |
| 重排/混合检索 | 已移除 / 未装配 | qwen3-rerank 2026-12-19 删除；`rag/hybrid/`（bigram 倒排 + RRF）保留代码与单测，按评测结论默认不装配 |
| 向量库 | pgvector（`pgvector/pgvector:pg17`） | 库 `dp`，表 `dp_embedding` |
| 业务库 | PostgreSQL（同实例） | 库 `bytecoach`：会话、消息、用户档案、提要 |
| 缓存 | Redis 7 | 仅存窗口快照（派生视图，可丢弃） |
| 工具协议 | MCP（Spring AI 1.0.0） | 服务端暴露 `retrieve`；客户端智谱搜索默认关闭（`mcp.client.enabled`） |
| 可观测 | Prometheus + Grafana 11.6 | 指标经 `/api/actuator/prometheus` 暴露 |
| 前端 | React 18 + Vite 5 | SSE 消费 `/api/streamChat` |

> 包名 `com.shanyangcode.infintechatagent` 与 artifactId `InfinteChat-Agent` 是历史命名，为保持依赖坐标与 git 历史连续而保留；对外名称统一为「拾语」。

## 接口

请求体：`{userId, sessionId, prompt, timezone?}`（`timezone` 是 IANA 时区名，缺省按 `Asia/Shanghai`）。

| 方法 | 路径 | 说明 |
| :--- | :--- | :--- |
| POST | `/api/chat` | 同步问答，返回纯文本 |
| POST | `/api/streamChat` | SSE 流式问答（前端使用） |
| POST | `/api/multiAgentChat` | 多 Agent 编排入口 |
| GET | `/api/history/sessions?userId=&limit=` | 会话列表（轮数、最后活跃时间、是否有提要） |
| GET | `/api/history/messages?userId=&sessionId=&beforeSeq=&limit=` | 某会话的历史消息，游标分页 |
| GET | `/api/history/search?userId=&q=&limit=` | 历史提问关键词搜索 |
| GET | `/api/profile?userId=` | 用户档案卡只读（写入只走工具，来源可回溯） |
| GET | `/api/actuator/health` · `/api/actuator/prometheus` | 健康检查与 Prometheus 指标 |

## 仓库地图

| 路径 | 内容 |
| :--- | :--- |
| `ai/` `agent/` `orchestrator/` | `AiServices` 装配、对话服务、多 Agent 编排 |
| `intent/` | FAQ 快答、三路并发识别、Skill 目录与工具裁剪 |
| `rag/` | 检索（稠密；`hybrid/` 混合检索保留未装配）、切块、增量索引与清单 |
| `tool/` `business/` | 本地工具（RAG / 档案 / 邮件 / 业务）与 `BusinessGateway` 契约、Mock 网关 |
| `memory/` | 窗口记忆、档案卡、会话提要、系统提示词装配 |
| `persist/` | MyBatis-Plus 持久化（`chat_session` / `chat_message` / `user_profile`） |
| `Monitor/` | 模型、检索、工具、意图指标与可观测日志 |
| `front/` · `prototype/` | React 前端；纸感编辑风改版的交互原型 |
| `src/main/resources/` | 提示词、`faq/faq.json`、`skills/`、知识库 `docs/`、`db/schema.sql` |
| `docs/` · `openspec/` | 设计文档、spec 与变更归档 |

## 测试与 CI

```bash
./mvnw test -DexcludedGroups=integration   # 单元测试 182 条，不需要中间件
./mvnw test                                # 连同 17 条 @Tag("integration") 集成测试，需要 PG + Redis + .env
```

- 集成测试覆盖摘要领取 / 写回、轮号分配、提示词注入、流式下的工具上下文等必须连真库才能验证的行为。
- CI（`.github/workflows/ci.yml`）：push / PR 到 `main` 时跑 `mvn -B -ntp -DexcludedGroups=integration package`，上传 surefire 报告与可执行 jar。
- 本地门禁（`.githooks/pre-push`）：push 前跑一遍单元测试，失败即中止推送；`git config core.hooksPath .githooks` 启用，`git push --no-verify` 可临时跳过。

## 已知边界

| 项 | 现状 |
| :--- | :--- |
| 输入输出护栏 | 已有输出护栏（PII 脱敏、虚假声明/编造工单号校验、流式句级）、建单确认硬校验（`ConsentGuard`）、档案指令过滤；**输入侧**护栏（超长/注入拒绝）未做 |
| 业务上游 | 演示期 `business.gateway: mock`（`data/mock` 三个 JSON）；HTTP 网关待接上游 |
| 检索 | 纯稠密 Top3 / minScore 0.70，无 rerank；无答案拒答率 0%（阈值偏松，待独立变更调） |
| 切块器 | `SentenceAggregationSplitter(500, 100, 80)`；无句号长表格不再超限/重复（2026-12-19 修复） |
| SSE 事件 | 只吐纯文本 token，尚无 `metadata / delta / end / error` 事件，前端看不到「正在检索 / 正在建单」状态 |
| RAG 评测 | 检索层：`evals/` 40 条评测集 + `RetrievalEvalIT`（Recall@3 34/34、无答案拒答率 0/6）；生成层评测未做 |
| 工单范围 | 只做创建与查询，不做升级；退款、改地址、取消订单仍引导人工 |

## 文档导航

统一索引见 [docs/README.md](docs/README.md)。

- [客服模块设计](docs/design/客服模块设计.md)（v1.2）—— 业务边界、话术约束、业务工具与上游契约
- [意图识别设计](docs/design/意图识别设计.md)（v1.4）—— FAQ 快答、三路并发识别、Skill 裁剪
- [技术架构图](docs/design/技术架构图.md)（v3.1）· [会话持久化设计](docs/design/会话持久化设计.md)
- [RAG 优化总结](docs/design/RAG优化总结.md) · [RAG 功能检查清单](docs/RAG功能检查清单.md)
- [迭代路线](docs/下一步.md)

## License

暂无。计划功能稳定后补 MIT 或 Apache-2.0；在此之前保留所有权利。
