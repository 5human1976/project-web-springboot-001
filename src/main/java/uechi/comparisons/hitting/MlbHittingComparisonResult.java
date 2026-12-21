package uechi.comparisons.hitting;

import java.util.List;
import java.util.Map;
import uechi.rankings.hitting.*;
import uechi.rankings.hitting.MlbHittingRankingCache.State;

/**
 * 【ソースファイル名】
 * MlbHittingComparisonResult.java
 *
 * 【概要】
 * 年度別の比較結果と選手単位の推移を保持します。
 *
 * 【作成日】2026-12-21
 * 【最終更新日】2026-12-21
 *
 * @author masa
 * @version 1.0
 */
record MlbHittingComparisonResult(MlbHittingComparisonCondition condition, Side a, Side b,
        List<MlbHittingRadarMetric> axes, List<Row> rows, List<Integer> years,
        Map<Long, Map<Integer, MlbHittingStats>> histories, List<String> warnings,
        List<MlbHittingRankingItem> candidatesA, List<MlbHittingRankingItem> candidatesB) {
    record Side(int season, long id, MlbHittingRankingItem item, State state, Boolean qualified,
            Map<MlbHittingRadarMetric, MlbHittingRadarService.Score> scores) {}
    record Row(MlbHittingMetric metric, String a, String b) {}

    List<Number> series(long id, MlbHittingComparisonMetric metric) {
        // 出場記録のない年の位置にはnullを残します。
        var history = histories.getOrDefault(id, Map.of());
        return years.stream().map(year -> metric.value(history.get(year))).toList();
    }

    List<Number> bars(MlbHittingComparisonMetric metric) {
        // それぞれの年度合算値を左右の順に並べます。
        return java.util.stream.Stream.of(a, b)
                .map(side -> metric.value(side.item() == null ? null : side.item().stats())).toList();
    }

    boolean radarVisible() {
        // 両側で計算できる軸が3つ以上ある場合に表示します。
        return axes.size() >= 3;
    }
}
