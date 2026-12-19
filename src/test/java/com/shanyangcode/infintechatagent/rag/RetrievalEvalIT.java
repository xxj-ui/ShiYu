package com.shanyangcode.infintechatagent.rag;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.ContentMetadata;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.rag.query.Query;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.io.BufferedWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 检索层评测（openspec: add-hybrid-rag 任务 1.3，设计 D8）。
 *
 * <p>读 {@code evals/datasets/retrieval-queries.jsonl}，直接调用 {@link ContentRetriever} Bean
 * （不经 LLM、不写业务表），把逐题结果与汇总指标写到 {@code evals/runs/retrieval-<ts>/}：
 * {@code config.json}、{@code results.jsonl}、{@code report.md}。
 *
 * <p>只做检索层指标：Recall@3（可答题返回片段里是否出现期望来源文档）
 * 与无答案拒答率（不可答题是否返回空结果）。
 */
@Tag("integration")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class RetrievalEvalIT {

    private static final Path DATASET = Paths.get("evals/datasets/retrieval-queries.jsonl");
    private static final Path RUNS_DIR = Paths.get("evals/runs");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Autowired
    private ContentRetriever contentRetriever;

    @Test
    @DisplayName("检索层评测：输出 Recall@3 与无答案拒答率到 evals/runs/")
    void runRetrievalEval() throws Exception {
        List<String> lines = Files.readAllLines(DATASET, StandardCharsets.UTF_8).stream()
                .filter(l -> !l.isBlank())
                .toList();
        assertEquals(40, lines.size(), "评测集应为 40 条（34 可答 + 6 不可答）");

        String ts = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        Path outDir = RUNS_DIR.resolve("retrieval-" + ts);
        Files.createDirectories(outDir);

        int answerableTotal = 0;
        int hitTotal = 0;
        int unanswerableTotal = 0;
        int refusedTotal = 0;
        long totalMs = 0L;
        List<Map<String, Object>> results = new ArrayList<>();

        for (String line : lines) {
            JsonNode node = MAPPER.readTree(line);
            String id = node.path("id").asText();
            String query = node.path("query").asText();
            boolean answerable = node.path("answerable").asBoolean(true);
            List<String> expectedDocs = new ArrayList<>();
            node.path("expected_docs").forEach(n -> expectedDocs.add(n.asText()));

            long start = System.nanoTime();
            List<Content> contents = contentRetriever.retrieve(Query.from(query));
            long elapsedMs = (System.nanoTime() - start) / 1_000_000L;
            totalMs += elapsedMs;

            List<String> returnedDocs = new ArrayList<>();
            List<Map<String, Object>> returned = new ArrayList<>();
            if (contents != null) {
                for (Content content : contents) {
                    String file = "未知文件";
                    String head = "";
                    Double score = null;
                    if (content != null && content.textSegment() != null) {
                        TextSegment segment = content.textSegment();
                        if (segment.metadata() != null) {
                            String raw = segment.metadata().getString("file_name");
                            if (raw != null && !raw.isBlank()) {
                                // 元数据里的 file_name 是相对语料根的路径（如 02-政策/退货运费.md），这里只取文件名比较
                                file = Paths.get(raw).getFileName().toString();
                            }
                        }
                        String text = segment.text() == null ? "" : segment.text();
                        head = text.length() > 60 ? text.substring(0, 60) : text;
                    }
                    if (content != null && content.metadata() != null) {
                        Object rawScore = content.metadata().get(ContentMetadata.SCORE);
                        if (rawScore instanceof Number number) {
                            score = number.doubleValue();
                        }
                    }
                    returnedDocs.add(file);
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("file", file);
                    item.put("score", score);
                    item.put("text_head", head);
                    returned.add(item);
                }
            }

            boolean hit = false;
            boolean refused = false;
            if (answerable) {
                answerableTotal++;
                hit = returnedDocs.stream().anyMatch(f -> expectedDocs.stream()
                        .anyMatch(e -> f.equals(e) || f.endsWith("/" + e)));
                if (hit) {
                    hitTotal++;
                }
            } else {
                unanswerableTotal++;
                refused = returnedDocs.isEmpty();
                if (refused) {
                    refusedTotal++;
                }
            }

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("id", id);
            result.put("query", query);
            result.put("answerable", answerable);
            result.put("expected_docs", expectedDocs);
            result.put("returned_docs", returnedDocs);
            result.put("returned", returned);
            result.put("hit", answerable ? hit : null);
            result.put("refused", answerable ? null : refused);
            result.put("elapsed_ms", elapsedMs);
            results.add(result);
        }

        // results.jsonl
        try (BufferedWriter writer = Files.newBufferedWriter(outDir.resolve("results.jsonl"), StandardCharsets.UTF_8)) {
            for (Map<String, Object> result : results) {
                writer.write(MAPPER.writeValueAsString(result));
                writer.newLine();
            }
        }

        // config.json
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("run_id", outDir.getFileName().toString());
        config.put("dataset", DATASET.toString().replace('\\', '/'));
        config.put("total", results.size());
        config.put("answerable", answerableTotal);
        config.put("unanswerable", unanswerableTotal);
        config.put("retriever", contentRetriever.getClass().getSimpleName());
        config.put("timestamp", LocalDateTime.now().toString());
        Files.writeString(outDir.resolve("config.json"), MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(config),
                StandardCharsets.UTF_8);

        // report.md
        double recall = answerableTotal == 0 ? 0.0 : (double) hitTotal / answerableTotal;
        double refusal = unanswerableTotal == 0 ? 0.0 : (double) refusedTotal / unanswerableTotal;
        double avgMs = results.isEmpty() ? 0.0 : (double) totalMs / results.size();

        StringBuilder report = new StringBuilder();
        report.append("# 检索层评测报告（").append(outDir.getFileName()).append("）\n\n");
        report.append("- 检索实现：").append(contentRetriever.getClass().getSimpleName()).append("\n");
        report.append("- 数据集：").append(DATASET.toString().replace('\\', '/'))
                .append("（").append(results.size()).append(" 条：").append(answerableTotal)
                .append(" 可答 / ").append(unanswerableTotal).append(" 不可答）\n");
        report.append(String.format(Locale.ROOT, "- **Recall@3**：%d/%d = %.2f%%%n", hitTotal, answerableTotal, recall * 100));
        report.append(String.format(Locale.ROOT, "- **无答案拒答率**：%d/%d = %.2f%%%n", refusedTotal, unanswerableTotal, refusal * 100));
        report.append(String.format(Locale.ROOT, "- 平均检索耗时：%.1f ms（总计 %d ms）%n%n", avgMs, totalMs));
        report.append("## 逐题结果\n\n");
        report.append("| id | query | 可答 | 期望文档 | 返回文档（top3） | 结果 |\n");
        report.append("| :--- | :--- | :--- | :--- | :--- | :--- |\n");
        for (Map<String, Object> r : results) {
            boolean answerable = (Boolean) r.get("answerable");
            String outcome;
            if (answerable) {
                outcome = Boolean.TRUE.equals(r.get("hit")) ? "命中" : "未命中";
            } else {
                outcome = Boolean.TRUE.equals(r.get("refused")) ? "拒答" : "误召回";
            }
            report.append("| ").append(r.get("id"))
                    .append(" | ").append(String.valueOf(r.get("query")).replace("|", "\\|"))
                    .append(" | ").append(answerable ? "是" : "否")
                    .append(" | ").append(String.join(", ", (List<String>) r.get("expected_docs")))
                    .append(" | ").append(String.join(", ", (List<String>) r.get("returned_docs")))
                    .append(" | ").append(outcome).append(" |\n");
        }
        Files.writeString(outDir.resolve("report.md"), report.toString(), StandardCharsets.UTF_8);

        System.out.printf(Locale.ROOT,
                "[RetrievalEval] dir=%s Recall@3=%d/%d(%.2f%%) 无答案拒答率=%d/%d(%.2f%%) avg=%sms%n",
                outDir.toAbsolutePath().normalize(), hitTotal, answerableTotal, recall * 100,
                refusedTotal, unanswerableTotal, refusal * 100, String.format(Locale.ROOT, "%.1f", avgMs));

        assertEquals(results.size(), Files.readAllLines(outDir.resolve("results.jsonl")).size());
        assertEquals(40, Files.readAllLines(outDir.resolve("results.jsonl")).size());
    }
}
