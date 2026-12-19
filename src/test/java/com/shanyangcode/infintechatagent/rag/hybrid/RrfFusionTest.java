package com.shanyangcode.infintechatagent.rag.hybrid;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RrfFusionTest {

    @Test
    @DisplayName("两路都命中的排前且标 both；k=60 压平名次差距")
    void bothRoutesRankFirst() {
        List<RrfFusion.Fused> fused = RrfFusion.fuse(List.of(
                new RrfFusion.Route("dense", List.of("a", "b", "c")),
                new RrfFusion.Route("keyword", List.of("b", "d"))), 60, 3);
        assertEquals("b", fused.get(0).id(), "两路都命中的 b 应排最前");
        assertTrue(fused.get(0).routes().containsAll(List.of("dense", "keyword")));
        assertEquals("a", fused.get(1).id());
        assertTrue(fused.stream().anyMatch(f -> f.id().equals("d")));
        // 第 1 名 1/61 与第 10 名 1/70 量级相近（差距被压平）
        assertEquals(1.0 / 61, fused.get(1).score(), 1e-9);
    }

    @Test
    @DisplayName("topK 截断与重复 id 去重")
    void topKAndDedupe() {
        List<RrfFusion.Fused> fused = RrfFusion.fuse(List.of(
                new RrfFusion.Route("dense", List.of("a", "a", "b", "c", "d"))), 60, 2);
        assertEquals(2, fused.size());
        assertEquals("a", fused.get(0).id());
        assertEquals(1.0 / 61, fused.get(0).score(), 1e-9, "同一路重复 id 不应重复计分");
        assertEquals("b", fused.get(1).id());
    }

    @Test
    @DisplayName("空路或 topK<=0 返回空")
    void emptyInputs() {
        assertTrue(RrfFusion.fuse(List.of(), 60, 3).isEmpty());
        assertTrue(RrfFusion.fuse(List.of(new RrfFusion.Route("dense", List.of())), 60, 3).isEmpty());
        assertTrue(RrfFusion.fuse(List.of(new RrfFusion.Route("dense", List.of("a"))), 60, 0).isEmpty());
    }
}
