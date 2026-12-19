package com.shanyangcode.infintechatagent.rag.incremental;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RagManifestVersionTest {

    @TempDir
    Path dir;

    @Test
    @DisplayName("旧版本清单（version=1）被丢弃：不视为存在、旧 vectorId 待清理、清单文件被删除")
    void oldVersionDiscarded() throws Exception {
        Path file = dir.resolve(".rag-manifest.json");
        Files.writeString(file, """
                {
                  "version": 1,
                  "updatedAt": "2026-12-13T19:28:58",
                  "entries": {
                    "02-政策/退货运费.md": {
                      "fileHash": "h1",
                      "fileVersion": 1,
                      "lastIndexed": "2026-12-13T19:28:58",
                      "chunks": [
                        {"vectorId": "old-1", "segmentHash": "s1", "chunkIndex": 0},
                        {"vectorId": "old-2", "segmentHash": "s2", "chunkIndex": 1}
                      ]
                    }
                  }
                }
                """, StandardCharsets.UTF_8);

        RagManifest manifest = new RagManifest(dir.toString());
        manifest.init();

        assertFalse(manifest.exists(), "版本不一致应视为无清单（触发全量重建）");
        assertFalse(Files.exists(file), "旧清单文件应被删除");
        assertEquals(List.of("old-1", "old-2"), manifest.consumeStaleVectorIds());
        assertTrue(manifest.consumeStaleVectorIds().isEmpty(), "取出后清空");

        // 重建后写入的是新版本（version=2）
        ManifestEntry entry = new ManifestEntry();
        entry.setFileHash("h");
        entry.setFileVersion(1);
        ManifestEntry.ChunkEntry chunk = new ManifestEntry.ChunkEntry();
        chunk.setVectorId("new-1");
        chunk.setChunkIndex(0);
        entry.setChunks(List.of(chunk));
        manifest.updateEntry("02-政策/退货运费.md", "h", 1, entry.getChunks());
        assertTrue(manifest.exists());
        String saved = Files.readString(file, StandardCharsets.UTF_8);
        assertTrue(saved.contains("\"version\" : 2"), saved);

        // 新版本再次加载能正常复用
        RagManifest reloaded = new RagManifest(dir.toString());
        reloaded.init();
        assertTrue(reloaded.exists());
        assertEquals(List.of("02-政策/退货运费.md"), reloaded.getAllFileNames());
        assertTrue(reloaded.consumeStaleVectorIds().isEmpty());
    }
}
