package com.shanyangcode.infintechatagent.rag.incremental;

import com.shanyangcode.infintechatagent.rag.SentenceAggregationSplitter;
import com.shanyangcode.infintechatagent.rag.hybrid.KeywordSearcher;
import dev.langchain4j.data.document.Document;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingStore;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 增量文档编排器 —— 方案二：段落级 Hash 差异检测。
 * <p>
 * 1. 扫描文档目录，对比 .rag-manifest.json 中的文件级 SHA256
 * 2. 文件未变 → 完全跳过（0 开销）
 * 3. 文件变化 → 重新切片，对比每个切片 hash，仅对新增/变更/删除执行 Embedding 或清理
 */
@Slf4j
@Component
public class IncrementalDocIngestor {

    @Resource
    private SentenceAggregationSplitter documentSplitter;

    @Resource
    private KeywordSearcher keywordSearcher;

    @Resource
    private EmbeddingModel embeddingModel;

    @Resource
    private EmbeddingStore<TextSegment> embeddingStore;

    @Resource
    private RagManifest ragManifest;

    @Value("${rag.docs-path}")
    private String docsPath;

    private static final DateTimeFormatter DTF = DateTimeFormatter.ISO_LOCAL_DATE_TIME;

    // ==================== 公开入口 ====================

    /**
     * 扫描整个文档目录，执行增量更新。
     * <p>由 RagAutoReloadJob 定时调用，RagDataLoader 启动时也会直接调一次。
     * 两条路径会并发进来，所以方法级加锁：清单是后写覆盖的，不加锁会让同一批文档被索引两遍，
     * 先写的那批向量失去清单引用成为孤儿，检索时会重复命中同一段内容。
     */
    public synchronized void scanAndUpdate() {
        Path root = Path.of(docsPath);
        if (!Files.isDirectory(root)) {
            log.warn("文档目录不存在: {}", docsPath);
            return;
        }

        log.info("===== 开始增量文档扫描 =====");

        // 当前存在的文件集合（标识 = 相对 docs-path 的路径）
        Set<String> currentFiles = new HashSet<>();
        int changedCount = 0, unchangedCount = 0, newCount = 0, deletedCount = 0;

        for (Path file : listDocFiles(root)) {
            String fileName = toDocKey(root, file);
            currentFiles.add(fileName);

            ManifestEntry oldEntry = ragManifest.getEntry(fileName);
            if (oldEntry == null) {
                // 全新文件，全量索引
                log.info("📄 新文件: {}", fileName);
                processNewFile(file, fileName);
                newCount++;
            } else {
                // 检查文件 hash 是否变化
                String oldHash = oldEntry.getFileHash();
                String newHash = sha256(file);
                if (!newHash.equals(oldHash)) {
                    log.info("📝 文件已修改: {} (版本: {} -> {})", fileName,
                            oldEntry.getFileVersion(), oldEntry.getFileVersion() + 1);
                    processModifiedFile(file, fileName, oldEntry);
                    changedCount++;
                } else {
                    unchangedCount++;
                }
            }
        }

        // 处理已被物理删除的文件
        List<String> manifestFiles = ragManifest.getAllFileNames();
        for (String fileName : manifestFiles) {
            if (!currentFiles.contains(fileName)) {
                log.info("🗑️ 文件已删除: {}", fileName);
                processDeletedFile(fileName);
                deletedCount++;
            }
        }

        log.info("===== 增量扫描完成 — 新增: {}, 修改: {}, 跳过: {}, 删除: {} =====",
                newCount, changedCount, unchangedCount, deletedCount);
    }

    /**
     * 当外部添加知识点后，同步更新清单（避免下次全量扫描重复处理）。
     * 由 AiChatController 和 RagTool 在 insert 后调用。
     */
    public void syncAfterInsert(String fileName) {
        File file = new File(docsPath, fileName);
        if (!file.exists()) {
            log.warn("syncAfterInsert 文件不存在: {}", fileName);
            return;
        }
        ManifestEntry oldEntry = ragManifest.getEntry(fileName);
        if (oldEntry != null) {
            // 文件已存在，更新 hash 和版本号（已有切片保持不变）
            String newHash = sha256(file);
            ragManifest.updateEntry(fileName, newHash,
                    oldEntry.getFileVersion() + 1, oldEntry.getChunks());
        }
        // 如果清单中还不存在，下次扫描会处理
    }

    // ==================== 内部处理 ====================

    /** 全新文件：全量切片 → 全量 Embedding → 记录清单 */
    private void processNewFile(Path filePath, String fileName) {
        try {
            String content = Files.readString(filePath, StandardCharsets.UTF_8);
            if (content.isBlank()) {
                log.warn("空文件，跳过: {}", fileName);
                return;
            }

            // 1. 切片
            Document doc = Document.from(content, Metadata.from("file_name", fileName));
            List<TextSegment> segments = documentSplitter.split(doc);

            // 2. 变换文本（与 RagConfig.textSegmentTransformer 保持一致）
            List<TextSegment> transformed = transformSegments(segments, fileName);

            // 3. 全部嵌入并入库（失败回滚已写入的向量）
            List<String> newIds = new ArrayList<>();
            List<ManifestEntry.ChunkEntry> chunkEntries = new ArrayList<>(transformed.size());
            try {
                for (int i = 0; i < transformed.size(); i++) {
                    TextSegment seg = transformed.get(i);
                    Embedding embedding = embeddingModel.embed(seg.text()).content();
                    String vectorId = embeddingStore.add(embedding, seg);
                    newIds.add(vectorId);
                    ManifestEntry.ChunkEntry ce = new ManifestEntry.ChunkEntry();
                    ce.setVectorId(vectorId);
                    ce.setSegmentHash(sha256(seg.text()));
                    ce.setChunkIndex(i);
                    chunkEntries.add(ce);
                }
            } catch (Exception embedError) {
                rollbackNewVectors(newIds);
                throw embedError;
            }

            // 4. 更新清单 + 关键词索引
            ragManifest.updateEntry(fileName, sha256(filePath), 1, chunkEntries);
            for (int i = 0; i < chunkEntries.size(); i++) {
                keywordSearcher.index(chunkEntries.get(i).getVectorId(), transformed.get(i).text());
            }

            log.info("✅ 新文件索引完成: {} ({} 个切片)", fileName, chunkEntries.size());
        } catch (Exception e) {
            log.error("❌ 新文件索引失败: {}", fileName, e);
        }
    }

    /**
     * 已修改文件：整篇原子替换（openspec: add-hybrid-rag D6）。
     * 顺序：切块 → 嵌入写入新切片（得 newIds）→ 成功后再删旧切片 → 更新清单与关键词索引。
     * 任一步在删除旧切片之前失败：移除刚写入的新向量、清单不动（旧切片仍可检索）。
     */
    private void processModifiedFile(Path filePath, String fileName, ManifestEntry oldEntry) {
        List<String> newIds = new ArrayList<>();
        try {
            String content = Files.readString(filePath, StandardCharsets.UTF_8);
            if (content.isBlank()) {
                log.warn("文件变空，清理所有切片: {}", fileName);
                processDeletedFile(fileName);
                return;
            }

            // 1. 切片 + 变换文本
            Document doc = Document.from(content, Metadata.from("file_name", fileName));
            List<TextSegment> transformed = transformSegments(documentSplitter.split(doc), fileName);

            // 2. 先嵌入并写入新切片
            List<ManifestEntry.ChunkEntry> newEntries = new ArrayList<>(transformed.size());
            for (int i = 0; i < transformed.size(); i++) {
                TextSegment seg = transformed.get(i);
                Embedding embedding = embeddingModel.embed(seg.text()).content();
                String vectorId = embeddingStore.add(embedding, seg);
                newIds.add(vectorId);
                ManifestEntry.ChunkEntry ce = new ManifestEntry.ChunkEntry();
                ce.setVectorId(vectorId);
                ce.setSegmentHash(sha256(seg.text()));
                ce.setChunkIndex(i);
                newEntries.add(ce);
            }

            // 3. 新切片都写成功后再删旧切片
            List<String> oldIds = oldEntry.getChunks() == null ? List.of() : oldEntry.getChunks().stream()
                    .map(ManifestEntry.ChunkEntry::getVectorId)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toList());
            if (!oldIds.isEmpty()) {
                embeddingStore.removeAll(oldIds);
                for (String oldId : oldIds) {
                    keywordSearcher.remove(oldId);
                }
                log.info("  删除 {} 个旧切片", oldIds.size());
            }

            // 4. 更新关键词索引与清单
            for (int i = 0; i < newEntries.size(); i++) {
                keywordSearcher.index(newEntries.get(i).getVectorId(), transformed.get(i).text());
            }
            ragManifest.updateEntry(fileName, sha256(filePath),
                    oldEntry.getFileVersion() + 1, newEntries);

            log.info("✅ 增量索引完成（整篇原子替换）: {} — 新切片: {}, 旧切片: {}",
                    fileName, newEntries.size(), oldIds.size());
        } catch (Exception e) {
            rollbackNewVectors(newIds);
            log.error("❌ 增量索引失败（已回滚新切片，旧切片保留可检索）: {}", fileName, e);
        }
    }

    /** 回滚刚写入的新切片向量与关键词索引 */
    private void rollbackNewVectors(List<String> newIds) {
        if (newIds == null || newIds.isEmpty()) {
            return;
        }
        try {
            embeddingStore.removeAll(newIds);
        } catch (Exception ex) {
            log.warn("回滚新向量失败: {}", ex.toString());
        }
        for (String id : newIds) {
            keywordSearcher.remove(id);
        }
    }

    /** 文件已被物理删除 → 清理所有切片 + 移除清单条目 */
    private void processDeletedFile(String fileName) {
        ManifestEntry entry = ragManifest.getEntry(fileName);
        if (entry == null) return;

        List<String> ids = entry.getChunks().stream()
                .map(ManifestEntry.ChunkEntry::getVectorId)
                .filter(Objects::nonNull)
                .collect(Collectors.toList());

        if (!ids.isEmpty()) {
            embeddingStore.removeAll(ids);
            for (String id : ids) {
                keywordSearcher.remove(id);
            }
            log.info("  清理 {} 个切片向量", ids.size());
        }
        ragManifest.removeEntry(fileName);
    }

    // ==================== 工具方法 ====================

    /**
     * 递归列出文档目录下的 .md / .txt，跳过隐藏文件与隐藏目录（如 .git、.rag-manifest.json）。
     * <p>只扫顶层会让 docs-kb/01-产品/xxx.md 这类按主题分目录的知识库整批漏掉。
     */
    private List<Path> listDocFiles(Path root) {
        try (Stream<Path> walk = Files.walk(root)) {
            return walk.filter(Files::isRegularFile)
                    .filter(this::isDocFile)
                    .filter(p -> !hasHiddenSegment(root, p))
                    .sorted()
                    .collect(Collectors.toList());
        } catch (IOException e) {
            log.error("扫描文档目录失败: {}", root, e);
            return List.of();
        }
    }

    private boolean isDocFile(Path path) {
        String name = path.getFileName().toString();
        return name.endsWith(".md") || name.endsWith(".txt");
    }

    private boolean hasHiddenSegment(Path root, Path file) {
        for (Path segment : root.relativize(file)) {
            if (segment.toString().startsWith(".")) {
                return true;
            }
        }
        return false;
    }

    /**
     * 文档标识：相对 docs-path 的路径，统一用 '/' 分隔。
     * <p>用它而不是纯文件名，是因为按主题分目录后不同目录下会有同名文档（如都叫「常见问题.md」），
     * 纯文件名做 key 会让清单与向量元数据互相覆盖。
     */
    private String toDocKey(Path root, Path file) {
        return root.relativize(file).toString().replace(File.separatorChar, '/');
    }

    /** 与 RagConfig.textSegmentTransformer 保持一致 */
    private List<TextSegment> transformSegments(List<TextSegment> segments, String fileName) {
        return segments.stream()
                .map(seg -> TextSegment.from(
                        fileName + "\n" + seg.text(),
                        seg.metadata()
                ))
                .collect(Collectors.toList());
    }

    // ==================== SHA256 工具 ====================

    public static String sha256(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(text.getBytes(StandardCharsets.UTF_8));
            return bytesToHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("SHA-256 not available", e);
        }
    }

    public static String sha256(File file) {
        try {
            byte[] content = Files.readAllBytes(file.toPath());
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(content);
            return bytesToHex(digest);
        } catch (Exception e) {
            log.warn("计算文件 hash 失败: {}", file.getName(), e);
            return "";
        }
    }

    public static String sha256(Path path) {
        return sha256(path.toFile());
    }

    private static String bytesToHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }
}
