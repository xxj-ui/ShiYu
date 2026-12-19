# Proposal

## Why

检索链路目前是「纯向量粗排（maxResults=10, minScore=0.70）+ qwen3-rerank 精排 Top3」。精排因 `DASHSCOPE_API_KEY` 401 一直降级，实际生效的只有纯向量；而客服语料（17 篇政策）里有大量精确词——「价保」「运费险」「10 元」「七天无理由」「已激活」——纯向量召回不稳定。同时 `RecursiveDocumentSplitter(800, 200)` 有无句号长文本时 overlap 叠加的缺陷，改文件时「先删旧切片再嵌入」中途失败会让该篇内容缺失。语料刚补到 17 篇、评测集准备开写，正是把检索搬成「稠密 + 关键词 + RRF」混合检索并先在检索层评测上证明收益的时机。

## What Changes

- **新增检索层评测集与基线**：`evals/datasets/retrieval-queries.jsonl`（40 条 query：每篇语料 2~3 条 + 若干无答案 query，带 gold 文档与是否可答标记）与运行产物目录 `evals/runs/<ts>/`；先在当前纯向量链路上跑出基线（Recall@3、无答案拒答率）。
- **切块器替换**：新增 `SentenceAggregationSplitter`（size=500、overlap=100、短块并入邻块），替换并删除 `RecursiveDocumentSplitter`；顺带修掉 overlap 叠加缺陷。
- **混合检索**：新增关键词路（字符 bigram + 英文/数字整词，内存倒排，**不引入新依赖**）与 RRF 融合（k=60、两路各 recall 20、融合 top 3）；`ContentRetriever` 实现改为混合检索。
- **精排移除**：删除 `QwenRerankClient`、`ReRankingContentRetriever` 及对应测试，默认链路不再调用 qwen3-rerank（401 不再影响检索）。
- **拒答语义保留**：稠密路继续使用 `minScore=0.70`；关键词路设最低命中门槛；两路皆空才视为「未查到」，`RagTool.retrieve` 仍返回空串。
- **导入流程原子化**：`IncrementalDocIngestor` 改文件时改为「先嵌入新切片拿到新 vectorId → 再删除旧切片 → 更新清单」，失败不丢旧数据。
- **重建向量库**：切块器与 embedding 文本签名变化，需要一次全量重建（清空 `dp_embedding` 与 `.rag-manifest.json` 后启动）。
- **指标与日志**：`RagMetricsCollector` 增加检索路由（dense / keyword / both）标签；日志打印两路命中数与融合结果。

## Capabilities

### New Capabilities

- `chat/rag-retrieval`: 知识库检索能力——切块规则、稠密+关键词+RRF 混合检索与拒答语义、增量导入的原子性与重建要求、检索层评测口径。

### Modified Capabilities

（无：`chat/customer-service` 中「产品与政策信息必须检索后回答」的行为要求不变，仍是先检索再作答、未查到按边界处理。）

## Impact

- **代码（main）**
  - `config/RagConfig.java:46-49`（切块器 Bean）、`:51-61`（Ingestor 装配）、`:67-90`（ContentRetriever 装配、粗排参数）
  - `rag/RecursiveDocumentSplitter.java`、`rag/QwenRerankClient.java`、`rag/ReRankingContentRetriever.java`（删除）
  - 新增 `rag/SentenceAggregationSplitter.java`、`rag/hybrid/KeywordSearcher.java`、`rag/hybrid/RrfFusion.java`、`rag/hybrid/HybridContentRetriever.java`
  - `rag/incremental/IncrementalDocIngestor.java:139-166`（新文件）、`:167-272`（改文件顺序）、`:274-289`（删除）
  - `rag/incremental/RagManifest.java`（清单版本号，触发全量重建）
  - `tool/RagTool.java:46-110`（签名与返回契约不变，仅分数来源说明调整）
  - `Monitor/RagMetricsCollector.java`（route 标签）
- **代码（test）**
  - 删除 `rag/QwenRerankClientTest.java`、`rag/ReRankingContentRetrieverTest.java`
  - 新增切块器、RRF、关键词路、混合检索的单元测试
- **数据**：`dp_embedding` 表需清空重建；`.rag-manifest.json` 同步重建（17 篇仍各 1 块，因均 < 500 字符）
- **配置**：`application.yml` 的 `rag.docs-path` 不变；`DASHSCOPE_API_KEY` 不再被检索链路使用
- **文档**：`docs/design/RAG优化总结.md`、`docs/design/技术架构图.md`、`docs/design/客服模块设计.md`（§10 债项）、`docs/RAG功能检查清单.md`、`docs/下一步.md`、`README.md`
- **新增目录**：`evals/`（datasets 为输入、runs 为产出，二者分开）
