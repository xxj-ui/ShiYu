# Tasks

## 1. 项目身份更名

- [x] 1.1 `application.yml:8` 的 `spring.application.name` 改为 `ShiYu`，验证方式：启动后日志行前缀显示 `[ShiYu]`（由用户启动确认）
- [x] 1.2 确认不更名包与坐标：`pom.xml` 的 `artifactId` 与包名 `com.shanyangcode.infintechatagent` 保持原样，验证方式：`git diff pom.xml` 无依赖坐标变更，`git diff --stat src/main/java` 不出现整包重命名
- [x] 1.3 `front/index.html:6` 的 `<title>` 改为「拾语·智能客服」（源码已改；`front/dist` 需重新构建后浏览器才显示新标题）

## 2. 知识库语料与检索参数

- [x] 2.1 新建客服语料目录，按 `01-产品 / 02-政策 / 03-操作` 分层，一文件一主题，验证方式：目录内文件数与规划一致，且无超过 800 字的单文件（避免整篇变一块）
- [x] 2.2 `application.yml:98` 的 `rag.docs-path` 指向新目录，验证方式：启动日志的文档扫描路径为新目录
- [x] 2.3 旧目录 `D:\Java-Project\Java-for-job\.rag-manifest.json` 改名为 `.rag-manifest.json.bak`，验证方式：`ls` 确认新名存在、原名不存在
- [x] 2.4 `TRUNCATE dp_embedding` 并记录前后行数，验证方式：清空后 `SELECT count(*)` 为 0；启动重灌后等于新片段总数
- [x] 2.5 检索参数改为 `maxResults=10`、`minScore=0.70`、`finalTopN=3`，验证方式：启动日志打印这三个值；问一个政策问题，`[RagTool] 检索成功，命中 N 条` 中 N ≤ 3

## 3. 系统提示词重写

- [x] 3.1 按 spec `chat/customer-service` 重写 `resources/system-prompt/chat-bot.txt`：角色 / 动作规则 / 能力边界（无工具）/ 输出格式四段，验证方式：读文件确认四段齐全，且不含「八股」「面试」
- [x] 3.2 能力边界段必须写死两条禁止：不得声称已受理或已登记、不得生成 `SY-` 编号，验证方式：读文件确认两条禁语存在
- [x] 3.3 确认规则段位于 base 最前，验证方式：读 `memory/prompt/SystemPromptAssembler.java`，确认档案段与会话提要追加在 base 之后，规则不会被追加内容稀释

## 4. 删除知识库写入能力

- [x] 4.1 删除 `tool/RagTool.java` 中 `addKnowledgeToRag` 与私有方法 `appendToFile`，验证方式：编译通过；启动日志的工具清单不含该方法
- [x] 4.2 删除 `controller/AiChatController.java` 的 `POST /insert` 与 `KnowledgeRequest` DTO，验证方式：`curl -X POST /api/insert` 返回 404；`grep -r KnowledgeRequest src/` 无结果

## 5. 工具描述对齐客服域

- [x] 5.1 改 `tool/RagTool.java` 的 `retrieve` 工具描述为客服知识库语义，验证方式：读注解确认不再出现「项目文档 / 历史问答」
- [x] 5.2 保留 `EmailTool` 与三个档案工具不动，验证方式：启动日志工具清单包含 `sendEmail`、`saveProfile`、`deleteProfile`、`listProfile`

## 6. 前端与品牌

- [x] 6.1 `front/src/components/Sidebar.jsx:22-24` 的品牌名与 `title` 改为「拾语·智能客服」（源码已改；需重新构建前端产物）
- [x] 6.2 确认前端不传 `userId` 之外的改动，验证方式：`git diff front/src` 只涉及品牌字符串

## 7. 文档背景改造

- [x] 7.1 新建 `docs/design/客服模块设计.md`（v1.0）：模块边界、依赖、数据流、配置项、语料规范、话术边界、验收口径、与下一轮衔接点，验证方式：文档存在且含以上 8 个小节
- [x] 7.2 `docs/design/技术架构图.md` 升到 v3.0：分层图、工具清单、链路时序、技术栈说明、已知缺口全部改为客服域；变更记录写「八股口径 → 客服口径」，验证方式：全文 `grep -c "八股\|面试"` 为 0
- [x] 7.3 `docs/design/会话持久化设计.md` 升到 v1.5：补「本轮表结构不变」说明，验证方式：文档未出现新增表定义
- [x] 7.4 `docs/design/RAG优化总结.md` 更新语料形态与检索参数新值，并记录切块实测结论（492 字 → 800/200 出 1 块；含表格时 overlap 叠加致 1797 字块），验证方式：文档包含这两条实测数字
- [x] 7.5 `docs/面试拷问清单.md` 就地重写为客服版并升到 v2.0，验证方式：全文无八股问答；问题列表覆盖本轮改动的每个模块
- [x] 7.6 `docs/下一步.md` 重写路线图（工单/认证/意图列为后续），`docs/README.md` 索引表更新并加入客服模块设计条目，验证方式：索引表中新增条目链接可达
- [x] 7.7 `README.md` 重写为拾语智能客服，注明包名 `infintechatagent` 为历史命名，验证方式：首屏无八股定位

## 8. 协作约定与工具上下文

- [x] 8.1 `CLAUDE.md` 的项目描述与文档索引表改为拾语/客服，验证方式：`git diff CLAUDE.md` 仅涉及描述与索引，协作约定条款（不自行启动、中文回答等）不变
- [x] 8.2 `openspec/config.yaml` 的 `context` 中项目描述与分层说明更新，验证方式：`openspec instructions create --json` 返回的 context 中不再出现「八股」

## 9. 逐条比对与端到端验证

- [ ] 9.1 文档与代码逐条比对：把 7.x 各文档中描述行为的句子与代码对照，任一对不上即视为未完成，验证方式：输出一份比对表（句子 / 代码位置 / 一致性结论）
- [x] 9.2 政策类问题：问「退货运费谁承担」，应触发检索并基于片段作答，验证方式：日志出现 `[RagTool] 检索成功`，回答条件与语料一致
- [x] 9.3 售后类问题：描述一个商品损坏问题，回复必须说明无法直接受理并给出提交路径，验证方式：回复中无「已受理/已登记」，且不含 `SY-` 编号
- [x] 9.4 进度类问题：说「我的工单处理到哪了」，回复必须索取工单号并指引查看渠道，验证方式：回复不描述任何工单状态
- [x] 9.5 构建与校验：`mvn -B -DskipTests clean compile` 通过（需先停服务，`target/*.log` 被占用会导致 clean 失败），`openspec validate add-customer-service-agent` 通过，验证方式：输出分别为 `BUILD SUCCESS` 与 `Change ... is valid`
- [ ] 9.6 回滚演练：按 `design.md` 的 Migration Plan 第 7 步切回八股语料，验证方式：切回后八股问题能召回，客服政策问题返回空

## 完成记录（2026-12-13）

- **已完成 30/32**。除下面两项外，全部按验证方式实测：
  - 启动日志：`[ShiYu]`、`maxResults=10, minScore=0.70`、`finalTopN=3`，重启后「查询预处理」日志 0 次
  - `dp_embedding` 清空前 420 行 / 17 个来源文件 → 清空后 0 → 重灌后 **13 行 / 13 个文件**（正好验证「一文件一块」）
  - `POST /api/insert` 返回 **404**
  - 三条对话实测：政策类（发票可补开）2.1s、售后类（加湿器漏水）4.0s、进度类 1.5s，回复均无「已受理/已登记/已创建工单/`SY-`」
  - 编译：`Compiling 83 source files` → `BUILD SUCCESS`（两次，含删 `QueryPreprocessor` 后）
  - `openspec validate add-customer-service-agent` 通过
- **未完成两项**：
  - `9.1` 文档与代码逐条比对表：只做了关键句抽查，未做全量表格
  - `9.6` 回滚演练：未实际切回八股语料验证
- **审计中发现的漏项（已补）**：`RagTool` 的 LangChain4j `@Tool` 描述仍是八股语义（「项目文档、业务知识、历史问答」），会直接作为工具说明发给模型；已改为客服语义，编译通过。**注意：此项需重启后生效。**
