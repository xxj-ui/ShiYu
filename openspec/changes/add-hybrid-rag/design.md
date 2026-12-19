# Design

## Context

现状检索链路与切块、增量索引的既有描述见 `docs/design/RAG优化总结.md`，语料规范见 `docs/design/客服模块设计.md` §6。要点：

- `RagTool.retrieve` 是模型与 MCP 的唯一检索入口，转发给 `ContentRetriever` Bean；当前 Bean 是 `ReRankingContentRetriever`（纯向量粗排 `maxResults=10 / minScore=0.70` → qwen3-rerank Top3，401 时降级为向量序）。
- 向量表 `dp_embedding`（512 维，bge-small-zh-v1.5），向量化文本为 `file_name + "\n" + chunk`（`RagConfig.java:52-61`）。
- 语料 17 篇，每篇 250~340 字，均 < 500 字，当前每篇 1 个切片。
- 增量索引：`RagManifest`（`.rag-manifest.json`，按相对路径记 `fileHash`/`fileVersion`/切片 `vectorId`） + `RagAutoReloadJob`（每 5 分钟） + `RagDataLoader`（清单不存在时全量）。
- 参考实现来自知问项目（`D:/Python-project/py_project01/ragdemo`）：`server/services/retrieval.py`（稠密 + PG 全文两路各 20 → `rrf_fuse(k=60, top_k=5)`）、`server/rag/rrf.py`、`server/rag/splitter.py`（句子聚合 500/100）、`server/rag/keyword_search.py`（jieba + 停用词 + 手动 OR 拼 tsquery 的两个坑）。

## Goals / Non-Goals

**Goals:**

- 检索质量可度量：先有纯向量基线，再有混合检索对比；指标为 Recall@3 与无答案拒答率。
- 零新增依赖、零新服务：全部在 Java 进程内实现，不引入 Python 服务、MinIO、Lucene 或 PG 扩展。
- 保持 `RagTool.retrieve` 的对外契约（入参检索语句、出参拼接文本、未查到返回空串）与「未查到 → 人工渠道」的拒答语义。

**Non-Goals:**

- 不搬知问的上传/解析/OCR/MinIO/`documents` 表与 FastAPI 服务。
- 不接入知问的 RAGAS 生成评测（生成质量评测属于后续评测集工作）。
- 不改提示词、工具描述、语料内容与检索参数的外部配置化。
- 不做多实例/分布式索引（当前单机部署）。

## Decisions

### D1 两段式推进：先评测基线，再切混合检索

Stage A 建检索层评测集并跑纯向量基线；Stage B 实现混合检索后在同一评测集上对比。若 Stage B 的 Recall@3 不高于基线，或可答题召回下降 / 无答案拒答率下降，则回退 Stage B（保留稠密路即可）。理由：这次搬迁的收益必须用数字证明，否则只是换实现。

### D2 关键词路：字符 bigram + 英文/数字整词、内存倒排

- 分词：中文连续串先去停用词表（沿用知问那份虚词/标点表），再切成字符 bigram（单字串保留自身）；ASCII 字母数字串小写整词。查询与文档使用同一函数。
- 索引：内存 `Map<token, List<(vectorId, tf)>>`，文档侧按 token 计数，打分用简版 BM25（或 tf × idf）；启动时从 `dp_embedding` 读 `(embedding_id, text)` 构建，`IncrementalDocIngestor` 增删改时同步维护。
- 门槛：查询实词单元至少命中 1 个才视为关键词路有结果（见 spec「未命中时保持查不到」）。
- 备选与不选理由：
  - jieba 分词（知问方案）：Java 无等价轻量库；引第三方分词器增加依赖。
  - Lucene SmartCN + BM25：更标准，但语料只有 17 篇、每篇 1 块，为它引一套索引框架不划算。
  - PG `tsvector + GIN`：需给 `dp_embedding` 加列、维护双写与迁移；知问用 `simple` 配置且中文分词在应用层，等于把 bigram 又做了一遍，只是搬进 DB。
- 失效条件：语料增长到数百篇或出现长文档时应改回 Lucene SmartCN 或 PG 全文。

### D3 稠密路保留 `minScore=0.70`，召回口径 20；RRF k=60，融合取 3

- 稠密路 `EmbeddingStoreContentRetriever` 改为 `maxResults=20, minScore=0.70`；关键词路取前 20；RRF 融合取 3 条（保持 `RagTool` 现在给模型的条数）。
- 稠密路阈值是「查不到就拒答」的闸门，必须保留；RRF 分数（约 0.01~0.03 量级）与余弦相似度不可比，不能把 RRF 分当阈值用。
- `RagTool` 展示分数字符串：语义路命中时保留原 similarity，仅关键词命中时显示 `关键词`；同时附来源标记（`dense` / `keyword` / `both`）。
- 备选：RRF 后不做 3 条截断（给更多片段）——会让模型拿到无关片段、且与当前提示词「引用条数 ≤3」的口径不一致，不采用。

### D4 切块器：`SentenceAggregationSplitter(500, 100)`，删除 `RecursiveDocumentSplitter`

- 句子边界复用知问正则：`[。！？；!?;…\n]+` 与可跟空白的英文句号；贪心装块，相邻块保留 overlap=100 字；过短块（< 80 字）并入相邻块；不跨文件。切分粒度为字符数。
- 向量化文本继续 `file_name + "\n" + chunk`（`RagConfig.java:52-61` 的 transformer 不变）。
- 现状 17 篇均 < 500 字，切块器替换**当天不带来召回收益**，价值是消除 overlap 缺陷（`客服模块设计.md` §6.5）与支持将来长文档；这一点在评测报告里如实注明。
- 备选：保留 `RecursiveDocumentSplitter` 只修 overlap 缺陷——不采用，因为句子聚合更可解释且已验证；但删除前需确认 `RecursiveDocumentSplitter` 无其他引用（`grep` 结果：仅 `RagConfig` 与其自身）。

### D5 删除 qwen3-rerank 整套

- 删除 `rag/QwenRerankClient.java`、`rag/ReRankingContentRetriever.java` 及对应测试 `QwenRerankClientTest`、`ReRankingContentRetrieverTest`；`RagConfig` 不再注入 `QwenRerankClient`；`DASHSCOPE_API_KEY` 不再被检索链路读取。
- 代价：失去 cross-encoder 精排能力。若将来需要精排，作为第三路在 RRF 之前或之后再加（独立变更），不在本次预留开关。

### D6 导入流程改为「先写新、再删旧」，失败回滚新向量

- `processModifiedFile`（`IncrementalDocIngestor.java:167-272`）改为：
  1. 切块新内容 → 嵌入并写入向量库，收集 `newIds`；
  2. 成功后再 `removeAll(oldIds)`（`:235`）；
  3. 最后 `ragManifest.updateEntry`（`:261`）。
  4. 任一步在 2 之前失败：`removeAll(newIds)` 回滚，清单不动（旧切片仍可检索）。
- 理由：现顺序「先删过期切片再嵌入」中断时会让该篇缺内容；且新切片已写入但未入清单会成为可被检索到的孤儿向量，必须回滚。
- 放弃 chunk 级 diff（按 `segmentHash` 比对）改为整篇替换：切块规则已变，hash 全部失效；整篇替换语义更简单、与知问一致。

### D7 清单版本号触发全量重建

- `.rag-manifest.json` 的 `version` 从 1 升到 2（`RagManifest` 维护 `INDEX_VERSION` 常量）；`RagManifest.init()` 加载时若文件内 `version` 与常量不一致，按「无清单」处理并清空旧向量（逐条 `removeAll` 旧清单里的 vectorId），使 `RagDataLoader` 走全量重建。
- 理由：切块与向量化文本签名已变，旧切片若残留会与新切片混检；手工清库容易漏，写进代码可复现。

### D8 评测载体：`evals/` 数据集 + 手工触发的 JUnit 集成测试

- 布局：`evals/datasets/retrieval-queries.jsonl`（字段：`id`、`query`、`expected_docs`（文件名数组，可空）、`answerable`、`note`）+ `evals/runs/retrieval-<ts>/{config.json,results.jsonl,report.md}`（runs 不进版本库）。
- 运行器：`RetrievalEvalIT`（`@Tag("integration")` + `@SpringBootTest`，复用现有 `IntentRoutingIT` 的写法），读数据集直接调用 `ContentRetriever` Bean，不经 LLM、不写业务表；surefire 默认只跑 `*Test`，`*IT` 由用户手动执行。
- 指标：`Recall@3`（可答题的返回片段中是否存在 `expected_docs` 任意一篇的切片）；`无答案拒答率`（`answerable=false` 且返回为空的比例）；同时记录逐题命中的 `vectorId`/文件名/来源标记，便于分析。
- 备选：Python 脚本走 HTTP——需要给服务加检索调试端点或绕 `/api/chat`（要经过 LLM 与路由），不如进程内直接调 Bean 干净。

### D9 观测：`RagMetricsCollector` 增加来源标签

- 新增计数指标：`rag_retrieval_route_total{route=dense|keyword|both|empty}`；日志一行：`[Rag] route=both dense=3 keyword=2 fused=3`（沿用现有 `[RagTool]` / `[Rag]` 前缀风格，同步 `docs/RAG功能检查清单.md`）。
- 与现有 `RagMetricsCollector` 的耗时/命中指标并列，不删除既有指标；rerank 相关日志随 D5 一起消失。

## Risks / Trade-offs

- [bigram 关键词召回不如 jieba] → 由 Stage A/B 对比数字兜底；若关键词路拉低可答召回，提高门槛或退级（仅 dense），并在报告里记录失效结论。
- [当前 17 篇每篇 1 块，切块器替换看不出收益] → 评测报告如实写明；专门加 1 条长文档（>500 字、句号完整）与 1 条无句号表格文本的单元测试覆盖新切块器。
- [删除 rerank 后长查询精排缺失] → 语料仅 17 篇且 RRF 融合两路，风险低；若后续语料变大再评估第三路精排。
- [全量重建窗口期向量库为空/检索为空] → 由重建步骤（迁移）在无人使用时执行；重建期间 `retrieve` 返回空，系统按「未查到 + 人工渠道」答复，不报错。
- [重建失败遗留旧向量] → 清单版本号机制在启动时清旧向量，可重复执行（幂等）。
- [评测集 40 条的统计误差] → 仅用于同条件下 A/B 对比（同一批题同一环境），不对外报绝对通过率；结论只写相对差值。

## Migration Plan

1. Stage A：写入 `evals/datasets/retrieval-queries.jsonl`（40 条：17 篇 × 2 + 6 条无答案），跑 `RetrievalEvalIT` 记纯向量基线到 `evals/runs/`（不写库）。
2. Stage B 代码：切块器、关键词路、RRF、混合检索、删 rerank、导入原子化、清单版本号、指标与日志、单测。
3. 重启前删除 `.rag-manifest.json`（或依赖 D7 自动识别版本不一致）；启动后 `RagDataLoader` 全量重建 17 篇（日志应显示 17 篇各 1 块）。
4. 跑 `RetrievalEvalIT` 得 hybrid 结果，与基线对比写入 `evals/runs/<ts>/report.md` 与 `docs/design/RAG优化总结.md`。
5. 若 hybrid 不优于基线：保留稠密路（`RagConfig` 直接返回 `EmbeddingStoreContentRetriever`），关键词路不装配。
6. 回滚：代码回滚到本变更前并重建向量库（旧清单版本 1 + 旧切块器）。

## Open Questions

（无。三个影响实现的取舍——评测先行、关键词实现方式、rerank 去留——已在探索阶段确认。）
