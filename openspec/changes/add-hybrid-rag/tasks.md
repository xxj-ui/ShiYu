# Tasks

## 1. Stage A：检索层评测集与纯向量基线

- [x] 1.1 新建 `evals/datasets/retrieval-queries.jsonl`：40 条，其中 34 条可答题（17 篇语料各 2 条：标准问法 + 口语化问法，`expected_docs` 填文件名）与 6 条无答案题（`answerable:false`，`expected_docs:[]`，覆盖语料明确写不支持的与完全没写的主题）。验证：逐行 JSON 合法、`id` 唯一且 40 条、可答/不可答计数为 34/6、每个 `expected_docs` 文件名都在 `src/main/resources/docs/` 下存在（一条 python 校验命令跑通）。
- [x] 1.2 新建 `evals/README.md`：说明目录约定（`datasets/` 输入、`runs/` 产出且不入库）、字段含义、运行方式。验证：文件存在且字段说明与 1.1 的 jsonl 一致。
- [x] 1.3 新增 `RetrievalEvalIT`（`@Tag("integration")` + `@SpringBootTest`，仿 `IntentRoutingIT`）：读数据集、直接调用 `ContentRetriever` Bean（不经 LLM、不写业务表），输出 `evals/runs/retrieval-<ts>/{config.json,results.jsonl,report.md}`，报告含 **Recall@3** 与 **无答案拒答率**，逐题记录返回的 `vectorId`/文件名/来源标记。验证：编译通过；用 `D:/develop/python/python.exe` 之外的方式统一按项目已有命令跑测试不强求，若环境可用则由用户执行后报告文件存在且行数 = 40。
- [x] 1.4 在纯向量链路（未改检索前）跑一次 1.3，把基线数字（Recall@3、无答案拒答率、耗时）写进 `evals/runs/<ts>/report.md` 并在 `docs/design/RAG优化总结.md` 记一行基线口径（版本号 + 变更记录）。验证：`evals/runs/` 下存在一次 `retrieval-*` 目录且 `report.md` 含两个指标；文档有变更记录行。

## 2. 切块器替换

- [ ] 2.1 新增 `rag/SentenceAggregationSplitter.java`（size=500、overlap=100、min_size=80、不跨文件、句子边界 `[。！？；!?;…\n]+` 与可跟空白英文句号）。验证：新增单测 `SentenceAggregationSplitterTest` 覆盖「<500 字不切=1 块」「1200 字切成 3 块且块间 100 字重叠」「40 行无句号表格文本不产生 >500 字的块且同一段不重复」「空文本/纯空白返回空列表」，全部通过。
- [ ] 2.2 `config/RagConfig.java:46-49` 的 `recursiveDocumentSplitter` Bean 换成新切块器，删除 `rag/RecursiveDocumentSplitter.java`。验证：`grep -rn "RecursiveDocumentSplitter" src/` 无残留引用；编译通过。
- [ ] 2.3 更新文档：`docs/design/客服模块设计.md` §6.2/§6.5（切块规则、删除 overlap 缺陷债项）与 `docs/design/RAG优化总结.md` 切块章节，各自升版本号 + 变更记录。验证：两处文档含新版本记录且与代码参数（500/100/80）一致。

## 3. 混合检索（关键词路 + RRF + 装配与 rerank 移除）

- [ ] 3.1 新增 `rag/hybrid/KeywordTokenizer.java`：中文连续串去停用词后切字符 bigram（单字保留自身），ASCII 字母数字串小写整词；查询与文档同一函数。验证：单测覆盖「价保怎么申请 → 价保/怎么/么申…按规则」「HUM-4L-WH → hum/4l/wh」「纯停用词/标点 → 空」。
- [ ] 3.2 新增 `rag/hybrid/KeywordSearcher.java`：内存倒排 `token → (vectorId, tf)`，支持全量构建、增量 add/remove、search(topK)（tf × idf 打分），命中门槛为查询实词单元至少命中 1 个。验证：单测覆盖「命中返回按分降序」「无交集返回空」「remove 后不再命中」「纯停用词返回空」。
- [ ] 3.3 新增 `rag/hybrid/RrfFusion.java`：纯函数 `fuse(List<List<Hit>> routes, k=60, topK=3)`，返回带 `rrfScore` 与来源标记（dense/keyword/both）的结果。验证：单测覆盖「两路都命中的排前且标 both」「k=60 时第 1 名与第 10 名差距压平的量级」「topK 截断」。
- [ ] 3.4 新增 `rag/hybrid/HybridContentRetriever.java`（实现 LangChain4j `ContentRetriever`）：语义路 `maxResults=20, minScore=0.70`（沿用 `EmbeddingStoreContentRetriever`），关键词路 top20，RRF k=60 取 3；两路皆空返回空列表；每条结果附来源标记；日志打印 `[Rag] route=... dense=... keyword=... fused=...`。验证：单测（构造含可控 embeddingStore/embeddingModel/keywordSearcher 的实例）覆盖「两路皆空→空列表」「仅关键词命中→返回该条且标 keyword」「最多 3 条」；编译通过。
- [ ] 3.5 `RagConfig.java:67-90` 改为装配 `HybridContentRetriever`；删除 `rag/QwenRerankClient.java`、`rag/ReRankingContentRetriever.java` 及测试 `QwenRerankClientTest`、`ReRankingContentRetrieverTest`；`RagTool.java:46-110` 注释与分数展示调整（语义路保留原 similarity，仅关键词命中的显示「关键词」）。验证：`grep -rn "QwenRerankClient\|ReRankingContentRetriever" src/` 无残留；编译+单测通过。
- [ ] 3.6 启动时从 `dp_embedding` 读 `(embedding_id, text)` 构建关键词索引（新增组件或 `KeywordSearcher` 初始化），启动日志打印索引切片数。验证：用户启动后日志显示索引数 = 当前切片数（17）。

## 4. 导入流程原子化与全量重建

- [ ] 4.1 `IncrementalDocIngestor.processModifiedFile`（`:167-272`）改为「嵌入写入新切片得 `newIds` → 成功后再 `removeAll(oldIds)` → 更新清单」；中途失败 `removeAll(newIds)` 回滚且清单不动。验证：新增单测（mock `embeddingStore` 使写入/删除抛错）覆盖「嵌入失败后旧 vectorId 未被删除、新写入的 vectorId 被回滚、清单 hash 未变」。
- [ ] 4.2 `RagManifest` 增加 `INDEX_VERSION`（`.rag-manifest.json` 的 `version` 升为 2）；`init()` 加载到版本不一致的清单时按「无清单」处理，并按旧清单条目清空旧向量，使 `RagDataLoader` 走全量重建。验证：单测（写入 version=1 的临时清单文件 → 初始化后 `exists()` 为 false 且调用过 `removeAll`）；用户启动后日志显示全量重建 17 篇各 1 块。
- [ ] 4.3 `IncrementalDocIngestor` 在新增/修改/删除时同步更新 `KeywordSearcher` 索引。验证：单测覆盖「新增后关键词可命中该片」「删除后不再命中」。
- [ ] 4.4 重新跑 `RetrievalEvalIT`（hybrid），对比 1.4 基线：把 Recall@3 与无答案拒答率对比、逐题差异写进 `evals/runs/<ts>/report.md`，结论与数字同步到 `docs/design/RAG优化总结.md`（含「17 篇仍每篇 1 块，切块器替换当天无召回收益」的注明）；若 hybrid 的 Recall@3 不高于基线或拒答率下降，`RagConfig` 退回纯稠密装配并在报告记录。验证：报告文件同时含基线与 hybrid 两列数字与结论行。
- [ ] 4.5 更新 `docs/RAG功能检查清单.md`（新日志关键字 `[Rag] route=`、`[RagTool] 检索成功`）、`docs/design/技术架构图.md`（检索链路）、`docs/下一步.md`（P0-1 rerank 401 与 P1-5 切块缺陷标记为已解决/移除）与 `README.md`（切块器一行），各带变更记录。验证：五处与代码实际参数一致，`grep -rn "qwen3-rerank\|RecursiveDocumentSplitter(800" docs README.md` 不再出现失效描述。

## 5. 集成检查

- [ ] 5.1 全量编译 + 单元测试通过（`mvn -q -DskipITs test` 或项目等价命令；注意本机 maven 需按既有方式启动）。验证：构建输出 `BUILD SUCCESS` 且无失败用例；仅静态检查——**不自行启动服务**。
- [ ] 5.2 用户启动服务后做端到端冒烟 6 条：退货运费、运费险、价保、取消订单、支付方式、语料未覆盖主题；核对每条的要点与「未查到 + 人工渠道」，结果记入 `evals/runs/<ts>/report.md`。验证：6 条回复均与语料一致，未覆盖题走人工渠道。
- [ ] 5.3 `openspec validate --changes` 通过。验证：命令输出无错误。

## Workflow follow-up

- 归档前确认 5.1~5.3 全部勾选；归档命令由用户执行。
