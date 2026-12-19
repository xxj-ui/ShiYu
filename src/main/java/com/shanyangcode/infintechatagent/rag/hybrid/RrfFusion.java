package com.shanyangcode.infintechatagent.rag.hybrid;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 多路召回按名次融合（RRF，openspec: add-hybrid-rag D3）。
 *
 * <p>score(d) = Σ 1 / (k + rank_i(d))，k=60；只用名次，因为余弦相似度与关键词分数量纲不同不能相加。
 * 同一切片在多个路命中会累加分数并标注来源。
 */
public final class RrfFusion {

    public static final int DEFAULT_K = 60;

    public record Route(String name, List<String> ids) {
    }

    public record Fused(String id, double score, List<String> routes) {
        public boolean hitBy(String routeName) {
            return routes.contains(routeName);
        }
    }

    private RrfFusion() {
    }

    public static List<Fused> fuse(List<Route> routes, int k, int topK) {
        if (topK <= 0) {
            return List.of();
        }
        Map<String, Double> scores = new LinkedHashMap<>();
        Map<String, Set<String>> routeMap = new LinkedHashMap<>();
        if (routes != null) {
            for (Route route : routes) {
                if (route == null || route.ids() == null) {
                    continue;
                }
                Set<String> seenInRoute = new LinkedHashSet<>();
                int rank = 0;
                for (String id : route.ids()) {
                    if (id == null || !seenInRoute.add(id)) {
                        continue;
                    }
                    rank++;
                    scores.merge(id, 1.0 / (k + rank), Double::sum);
                    routeMap.computeIfAbsent(id, x -> new LinkedHashSet<>()).add(route.name());
                }
            }
        }
        List<Fused> fused = new ArrayList<>(scores.size());
        for (Map.Entry<String, Double> e : scores.entrySet()) {
            fused.add(new Fused(e.getKey(), e.getValue(), List.copyOf(routeMap.get(e.getKey()))));
        }
        fused.sort(Comparator.comparingDouble(Fused::score).reversed().thenComparing(Fused::id));
        return fused.size() > topK ? new ArrayList<>(fused.subList(0, topK)) : fused;
    }

    public static List<Fused> fuse(List<Route> routes, int topK) {
        return fuse(routes, DEFAULT_K, topK);
    }
}
