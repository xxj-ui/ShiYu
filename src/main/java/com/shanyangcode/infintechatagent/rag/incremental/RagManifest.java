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
    private static final DateTimeFormatter DTF = DateTimeFormatter.ISO_LOCAL_DATE_TIME;

    private final Path manifestPath;
    private final ObjectMapper objectMapper;
    private final ReentrantReadWriteLock rwLock = new ReentrantReadWriteLock();

    private ManifestData data;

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

    /** 清单文件是否存在 */
    public boolean exists() {
        return Files.exists(manifestPath);
    }

    // ========== 内部序列化 ==========

    @SuppressWarnings("unused")
    private static class ManifestData {
        private int version = 1;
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
            this.data = objectMapper.readValue(bytes, ManifestData.class);
            log.info("已加载增量清单: {} 个文件", data.entries.size());
        } catch (IOException e) {
            log.warn("读取增量清单失败，将重建: {}", e.getMessage());
            this.data = null;
        }
    }

    private void save() {
        try {
            if (this.data == null) return;
            this.data.updatedAt = LocalDateTime.now().format(DTF);
            // 确保父目录存在
            Files.createDirectories(manifestPath.getParent());
            objectMapper.writerWithDefaultPrettyPrinter().writeValue(manifestPath.toFile(), this.data);
        } catch (IOException e) {
            log.error("写入增量清单失败: {}", manifestPath, e);
        }
    }
}
