package com.shanyangcode.infintechatagent.rag.incremental;

import lombok.Data;

import java.util.List;

/**
 * 文件级版本信息，包含文件 hash 和所有切片的 hash 列表。
 */
@Data
public class ManifestEntry {

    /** 文件内容的 SHA256 */
    private String fileHash;

    /** 文件版本号，每次有变化 +1 */
    private int fileVersion;

    /** 最后索引时间 */
    private String lastIndexed;

    /** 切片列表 */
    private List<ChunkEntry> chunks;

    @Data
    public static class ChunkEntry {
        /** PgVector 中该向量记录的 ID */
        private String vectorId;

        /** 切片内容的 SHA256 */
        private String segmentHash;

        /** 切片在文件中的序号 */
        private int chunkIndex;
    }
}
