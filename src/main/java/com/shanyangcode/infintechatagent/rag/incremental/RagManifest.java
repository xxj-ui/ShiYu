package com.shanyangcode.infintechatagent.rag.incremental;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.stream.Collectors;

/**
 * 管理 .rag-manifest.json 的读写。
 * 记录每个文档文件的 hash 及其切片的 hash 列表，供 IncrementalDocIngestor 做差异检测。
 */
@Slf4j
@Component
public class RagManifest {

    private static final String MANIFEST_FILE = ".rag-manifest.json";
    /** 索引规则版本（切块规则/向量化文本签名变化时 +1）：与磁盘清单不一致时丢弃旧清单并全量重建 */
    public static final int INDEX_VERSION = 2;
    private static final DateTimeFormatter DTF = DateTimeFormatter.ISO_LOCAL_DATE_TIME;

    private final Path manifestPath;
    private final ObjectMapper objectMapper;
    private final ReentrantReadWriteLock rwLock = new ReentrantReadWriteLock();

    private ManifestData data;
    /** 版本不一致被丢弃的旧清单里的 vectorId（启动时由调用方清理） */
    private final List<String> staleVectorIds = new ArrayList<>();

    public RagManifest(@Value("${rag.docs-path}") String docsPath) {
        this.manifestPath = Paths.get(docsPath, MANIFEST_FILE);
        this.objectMapper = new ObjectMapper()
                .registerModule(new JavaTimeModule());
    }

    @PostConstruct
    public void init() {
        load();
    }

    // ========== 公开方法 ==========

    /** 获取某文件的清单条目，若文件尚未记录返回 null */
    public ManifestEntry getEntry(String fileName) {
        rwLock.readLock().lock();
        try {
            ManifestData current = this.data;
            return current != null ? current.entries.get(fileName) : null;
        } finally {
            rwLock.readLock().unlock();
        }
    }

    /** 更新或新增一个文件的清单条目 */
    public void updateEntry(String fileName, String fileHash, int fileVersion,
                            List<ManifestEntry.ChunkEntry> chunks) {
        rwLock.writeLock().lock();
        try {
            if (this.data == null) {
                this.data = new ManifestData();
            }
            ManifestEntry entry = new ManifestEntry();
            entry.setFileHash(fileHash);
            entry.setFileVersion(fileVersion);
            entry.setLastIndexed(LocalDateTime.now().format(DTF));
            entry.setChunks(chunks);
            this.data.entries.put(fileName, entry);
            save();
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    /** 删除某文件的清单条目（物理文件已不存在时调用） */
    public void removeEntry(String fileName) {
        rwLock.writeLock().lock();
        try {
            if (this.data != null) {
                this.data.entries.remove(fileName);
                save();
            }
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    /** 获取清单中记录的所有文件名 */
    public List<String> getAllFileNames() {
        rwLock.readLock().lock();
        try {
            if (this.data == null) return List.of();
            return List.copyOf(this.data.entries.keySet());
        } finally {
            rwLock.readLock().unlock();
        }
    }

    /** 获取所有清单条目 */
    public Map<String, ManifestEntry> getAllEntries() {
        rwLock.readLock().lock();
        try {
            if (this.data == null) return Map.of();
            return Map.copyOf(this.data.entries);
        } finally {
            rwLock.readLock().unlock();
        }
    }

    /** 清单是否可用（文件存在且已成功加载当前版本） */
    public boolean exists() {
        return this.data != null && Files.exists(manifestPath);
    }

    /** 取出因版本升级而需要清理的旧向量 ID（取出后清空） */
    public List<String> consumeStaleVectorIds() {
        rwLock.writeLock().lock();
        try {
            List<String> out = List.copyOf(staleVectorIds);
            staleVectorIds.clear();
            return out;
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    // ========== 内部序列化 ==========

    @SuppressWarnings("unused")
    private static class ManifestData {
        private int version = INDEX_VERSION;
        private String updatedAt;
        private Map<String, ManifestEntry> entries = new LinkedHashMap<>();

        public int getVersion() { return version; }
        public void setVersion(int version) { this.version = version; }
        public String getUpdatedAt() { return updatedAt; }
        public void setUpdatedAt(String updatedAt) { this.updatedAt = updatedAt; }
        public Map<String, ManifestEntry> getEntries() { return entries; }
        public void setEntries(Map<String, ManifestEntry> entries) { this.entries = entries; }
    }

    private void load() {
        if (!Files.exists(manifestPath)) {
            log.info("增量清单不存在，将从头构建: {}", manifestPath);
            this.data = null;
            return;
        }
        try {
            byte[] bytes = Files.readAllBytes(manifestPath);
            ManifestData loaded = objectMapper.readValue(bytes, ManifestData.class);
            if (loaded.version != INDEX_VERSION) {
                // 索引规则升级：旧切片不能与新切片混检 → 丢弃旧清单、记下旧向量待清理、删文件触发全量重建
                List<String> stale = new ArrayList<>();
                if (loaded.entries != null) {
                    for (ManifestEntry entry : loaded.entries.values()) {
                        if (entry != null && entry.getChunks() != null) {
                            for (ManifestEntry.ChunkEntry chunk : entry.getChunks()) {
                                if (chunk != null && chunk.getVectorId() != null) {
                                    stale.add(chunk.getVectorId());
                                }
                            }
                        }
                    }
                }
                log.warn("增量清单版本不匹配（文件 {} ≠ 当前 {}），丢弃旧清单并标记清理 {} 个旧向量",
                        loaded.version, INDEX_VERSION, stale.size());
                staleVectorIds.clear();
                staleVectorIds.addAll(stale);
                this.data = null;
                Files.deleteIfExists(manifestPath);
                return;
            }
            this.data = loaded;
            log.info("已加载增量清单: {} 个文件", data.entries.size());
        } catch (IOException e) {
            log.warn("读取增量清单失败，将重建: {}", e.getMessage());
            this.data = null;
        }
    }

    private void save() {
        try {
            if (this.data == null) return;
            this.data.version = INDEX_VERSION;
            this.data.updatedAt = LocalDateTime.now().format(DTF);
            // 确保父目录存在
            Files.createDirectories(manifestPath.getParent());
            objectMapper.writerWithDefaultPrettyPrinter().writeValue(manifestPath.toFile(), this.data);
        } catch (IOException e) {
            log.error("写入增量清单失败: {}", manifestPath, e);
        }
    }
}
