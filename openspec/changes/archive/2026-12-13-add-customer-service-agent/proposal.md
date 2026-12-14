# Proposal

> **归档后修订（2026-12-13）**：身份认证不属于本模块。拾语作为主系统的一个模块被调用，
> `userId` / `sessionId` 由主系统传入并视为可信输入，本服务不做登录、token 与鉴权。
> 因此下文「身份能力（认证）留给后续迭代」「下一轮做认证」等表述**作废**；
> 下一轮只做 `ticket`（工单）。现行口径见 `CLAUDE.md` 的「身份边界」与
> `docs/design/客服模块设计.md` §1.3 / §9.1。

## Why

项目的代码骨架（记忆窗口、持久化、检索链路、MCP 双向、可观测）与业务域是解耦的，但**文档与对外表述全部绑死在「后端面试八股助手」上**：README、技术架构图、会话持久化设计、面试拷问清单、下一步路线图，外加系统提示词、语料、工具描述、档案白名单。

这导致两件事：

1. **叙事与能力不匹配**。项目自称 Agent，但业务是一问一答的八股问答，没有业务状态、没有可验证的副作用，讲故事时只能停在上游的 RAG。
2. **任何后续能力建设都无处落脚**。要做工单、要做意图分流，都得先有一个「客服」这个业务背景，否则新能力和旧话术互相矛盾。

因此本轮**只做背景更换**：把文档、话术、语料、与对外表述整体切到客服域，代码只做「让文档不撒谎」的最小配套。工具能力（工单）、身份能力（认证）、意图分流留给后续迭代，本轮不做。

## What Changes

- **BREAKING** 项目对外身份从「ByteCoach 后端面试八股助手」改为「拾语 ShiYu 智能客服」：`README.md`、`docs/` 全套文档、前端标题与侧边栏、`spring.application.name` 同步更名。包名 `com.shanyangcode.infintechatagent` 与 `artifactId` 保持不变，以维持 git 历史连续性。
- **BREAKING** 系统提示词整体重写：从「约束知识来源」改为「约束动作边界」。**因为本轮没有业务工具，话术必须明确「对话内无法直接受理售后」，不得声称已受理、不得生成工单号**。
- 知识库语料替换：新建客服语料目录并指向 `rag.docs-path`，清空 `dp_embedding` 旧向量，旧目录的 `.rag-manifest.json` 改名备份。
- 检索参数收紧：`maxResults 30→10`、`minScore 0.55→0.70`、`finalTopN 5→3`。
- **BREAKING** 删除知识库写入能力：`RagTool.addKnowledgeToRag`、私有方法 `appendToFile`、`POST /api/insert` 与 `KnowledgeRequest`。客服场景不允许模型或调用方任意改写知识库。
- 更新 `tool/RagTool.java` 中 `retrieve` 的工具描述为客服知识库语义。
- 新增设计文档 `docs/design/客服模块设计.md`，并把 `docs/` 其余文档背景切换到客服域（含版本号与变更记录留痕）。
- 更新 `CLAUDE.md` 的项目描述与文档索引表、`openspec/config.yaml` 的项目上下文，避免后续每次生成 artifact 都被灌入旧定位。
- 前端只改品牌文案，不改渲染逻辑。

## Capabilities

### New Capabilities

- `chat/customer-service`: 客服应答行为——客服身份与职责边界、政策类问题必须检索后回答、售后诉求必须如实说明无法直接受理、进度询问必须索取工单号并引导查看、禁止生成工单号、给出人工联系渠道、禁止承诺、检索不到不编造、输出格式。

### Modified Capabilities

无。本轮不改变任何既有能力的需求级行为：

- `chat/short-term-memory`、`chat/session-summary`：窗口与提要机制与业务域无关，不动。
- `chat/user-profile`：档案卡的 kind 白名单与敏感信息策略**本轮不调整**。关于「客服场景该记什么」尚待单独讨论——业务事实（会员等级、订单归属）应由系统查询而非模型记忆，档案卡应只承载偏好类信息，这一结论会不会改变白名单取值需要先讨论后定。

## Impact

### 文档（本轮主线）

| 文件 | 动作 | 目标版本 |
| :--- | :--- | :--- |
| `README.md` | 重写项目定位为智能客服，注明包名为历史命名 | — |
| `docs/README.md` | 索引表描述与适用场景改写，新增客服模块设计条目 | — |
| `docs/design/客服模块设计.md` | 新建：模块边界、依赖、数据流、配置项、语料规范、话术边界、验收口径 | v1.0 |
| `docs/design/技术架构图.md` | 域整体更换（分层图、工具清单、链路、技术栈说明、已知缺口） | v2.4 → v3.0 |
| `docs/design/会话持久化设计.md` | 仅补「本轮表结构不变」的说明；无新增表 | v1.4 → v1.5 |
| `docs/design/RAG优化总结.md` | 补语料形态与检索参数新值、切块实测结论 | — |
| `docs/RAG功能检查清单.md` | 阈值数字更新 | — |
| `docs/面试拷问清单.md` | 就地重写为客服版（保留文件名） | v1.3 → v2.0 |
| `docs/下一步.md` | 路线图换向，工单/认证/意图列为后续 | — |
| `CLAUDE.md` | 项目描述与文档索引表改为拾语/客服 | — |
| `openspec/config.yaml` | `context` 的项目描述与分层说明更新 | — |
| `docs/CI与推送门禁.md`、`docs/design/MEMORY_COMPRESSION_README.md`、`docs/测试压缩功能.md`、`简历.md` | 不动 | — |

### 代码与配置（最小配套，共 8 处）

| 文件 | 影响 |
| :--- | :--- |
| `application.yml:8` | `spring.application.name` → `ShiYu` |
| `application.yml:98` | `rag.docs-path` 指向客服语料目录 |
| `application.yml`（`rag` 检索三参数所在段） | `maxResults=10`、`minScore=0.70`、`finalTopN=3` |
| `resources/system-prompt/chat-bot.txt` | 全文重写（四段结构） |
| `tool/RagTool.java:138-175`、`:180-206` | 删除 `addKnowledgeToRag` 与 `appendToFile` |
| `controller/AiChatController.java:183-210` | 删除 `POST /insert`；连带删除 `KnowledgeRequest` DTO |
| `tool/RagTool.java:63-69` | `retrieve` 的工具描述改为客服知识库语义 |
| `front/index.html:6`、`front/src/components/Sidebar.jsx:22-24` | 品牌文案改为「拾语」 |

### 数据

- `dp_embedding`：清空后按新语料重灌。
- 旧语料目录 `D:\Java-Project\Java-for-job` 原样保留；其 `.rag-manifest.json` 改名为 `.rag-manifest.json.bak`，保证未来切回时能完整重灌。
- 本轮不新增、不修改任何数据库表。

## Out of scope

1. **工单能力**（`ticket` 表、建单/查单/转人工工具）——下一轮。
2. **身份认证**（登录、token、拦截器、废弃请求体 `userId`）——下一轮。
3. **意图识别 / 分类器 / 多 Agent 编排**——待有真实对话日志后再定。
4. **用户档案语义调整**（kind 白名单、`ProfileGuard` 的 PII 策略）——需先讨论「档案卡该记什么」，结论未定。
5. **前端结构化卡片渲染**——本轮只保证文字上不谎称已受理。
6. **订单 / 物流 / 退款**——无数据源。
7. **知识库切块器改造**——`RecursiveDocumentSplitter(800, 200)` 保持不变；已实测其在 FAQ 语料下「整篇文档成为一块」，本轮通过「一文件一主题」的语料组织规避。
8. **RAG 评测集**、**工具调用指标**、**已知缺陷修复**（切块器 overlap 叠加、`GlobalExceptionHandler` 把格式错误报 500）。
