# 检索层评测（evals/）

评测链路的输入与产出分目录存放：

- `datasets/retrieval-queries.jsonl`：评测输入（进版本库），每行一条：
  - `id`：唯一编号（`q-*` 可答 / `u-*` 不可答）
  - `query`：检索语句（模拟用户自然问法）
  - `expected_docs`：期望命中的来源文档文件名数组（不可答题为空数组）
  - `answerable`：语料是否覆盖该问题
  - `note`：出题说明（标准问法 / 口语化问法 / 未覆盖主题）
- `runs/retrieval-<ts>/`：运行产出（**不入版本库**，见 `.gitignore`）
  - `config.json`：本次运行的配置快照（数据集、检索实现、条数、时间）
  - `results.jsonl`：逐题明细（返回的文档/分数/耗时、是否命中、是否拒答）
  - `report.md`：汇总报告（Recall@3、无答案拒答率、逐题表）

## 运行方式

```bash
# 进程内直接调 ContentRetriever Bean（不经 LLM、不写业务表），需要本机 PG/向量库已就绪
sh scripts/mvnx.sh -o -B -ntp -Dtest=RetrievalEvalIT test
```

指标口径：

- **Recall@3**：可答题中，返回片段（最多 3 条）包含 `expected_docs` 任一篇的比例；
- **无答案拒答率**：不可答题中，检索返回空结果的比例（返回了任何片段即记为误召回）。
