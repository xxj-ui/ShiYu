package com.shanyangcode.infintechatagent.rag.incremental;

import com.shanyangcode.infintechatagent.rag.SentenceAggregationSplitter;
import com.shanyangcode.infintechatagent.rag.hybrid.KeywordSearcher;
import dev.langchain4j.data.document.Document;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import dev.langchain4j.store.embedding.EmbeddingStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class IncrementalDocIngestorAtomicTest {

    @TempDir
    Path docsDir;

    private EmbeddingModel embeddingModel;
    private EmbeddingStore<TextSegment> embeddingStore;
    private RagManifest ragManifest;
    private KeywordSearcher keywordSearcher;
    private IncrementalDocIngestor ingestor;

    @BeforeEach
    void setUp() throws Exception {
        writeLongDoc();

        embeddingModel = mock(EmbeddingModel.class);
        embeddingStore = mock(EmbeddingStore.class);
        ragManifest = mock(RagManifest.class);
        keywordSearcher = mock(KeywordSearcher.class);

        ingestor = new IncrementalDocIngestor();
        ReflectionTestUtils.setField(ingestor, "documentSplitter", new SentenceAggregationSplitter(500, 100, 80));
        ReflectionTestUtils.setField(ingestor, "embeddingModel", embeddingModel);
        ReflectionTestUtils.setField(ingestor, "embeddingStore", embeddingStore);
        ReflectionTestUtils.setField(ingestor, "ragManifest", ragManifest);
        ReflectionTestUtils.setField(ingestor, "keywordSearcher", keywordSearcher);
        ReflectionTestUtils.setField(ingestor, "docsPath", docsDir.toString());

        ManifestEntry oldEntry = new ManifestEntry();
        oldEntry.setFileHash("old-hash");
        oldEntry.setFileVersion(1);
        ManifestEntry.ChunkEntry oldChunk = new ManifestEntry.ChunkEntry();
        oldChunk.setVectorId("old-vec");
        oldChunk.setSegmentHash("old-seg");
        oldChunk.setChunkIndex(0);
        oldEntry.setChunks(List.of(oldChunk));
        when(ragManifest.getEntry("退货运费.md")).thenReturn(oldEntry);
        when(ragManifest.getAllFileNames()).thenReturn(List.of("退货运费.md"));
    }

    /** 600 字（12 句 × 50 字）→ 新切块器切成 2 块 */
    private void writeLongDoc() throws Exception {
        String sentence = "测".repeat(49) + "。";
        Files.writeString(docsDir.resolve("退货运费.md"), sentence.repeat(12), StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("改文件嵌入失败：回滚已写入的新向量，旧切片不删、清单不动")
    void embedFailureRollsBackAndKeepsOld() {
        when(embeddingModel.embed(anyString()))
                .thenReturn(Response.from(Embedding.from(new float[]{0.1f})))
                .thenThrow(new RuntimeException("embed boom"));
        when(embeddingStore.add(any(Embedding.class), any(TextSegment.class))).thenReturn("new-vec-1");

        ingestor.scanAndUpdate();

        verify(embeddingStore).removeAll(List.of("new-vec-1"));
        verify(keywordSearcher).remove("new-vec-1");
        verify(embeddingStore, never()).removeAll(List.of("old-vec"));
        verify(ragManifest, never()).updateEntry(anyString(), anyString(), anyInt(), any());
        verify(keywordSearcher, never()).index(anyString(), anyString());
    }

    @Test
    @DisplayName("改文件成功：先写新切片再删旧切片，最后更新清单与关键词索引")
    void successWritesNewThenDeletesOld() {
        when(embeddingModel.embed(anyString()))
                .thenReturn(Response.from(Embedding.from(new float[]{0.1f})));
        when(embeddingStore.add(any(Embedding.class), any(TextSegment.class)))
                .thenReturn("new-vec-1", "new-vec-2");
        ingestor.scanAndUpdate();

        verify(embeddingStore, times(2)).add(any(Embedding.class), any(TextSegment.class));
        verify(embeddingStore).removeAll(List.of("old-vec"));
        verify(keywordSearcher).remove("old-vec");
        verify(keywordSearcher).index(eq("new-vec-1"), anyString());
        verify(keywordSearcher).index(eq("new-vec-2"), anyString());
        verify(ragManifest).updateEntry(eq("退货运费.md"), anyString(), eq(2), any());
        assertTrue(true);
    }
}
