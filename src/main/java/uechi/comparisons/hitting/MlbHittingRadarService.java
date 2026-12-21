package uechi.comparisons.hitting;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;
import uechi.rankings.hitting.MlbHittingStats;

/**
 * 【ソースファイル名】
 * MlbHittingRadarService.java
 *
 * 【概要】
 * 各年度の規定打席到達者を基準に中央百分位を算出します。
 *
 * 【作成日】2026-12-21
 * 【最終更新日】2026-12-21
 *
 * @author masa
 * @version 1.0
 */
@org.springframework.stereotype.Service
class MlbHittingRadarService {
    record Score(BigDecimal percentile, int population) {}

    Map<MlbHittingRadarMetric, Score> evaluate(MlbHittingStats stats, List<MlbHittingStats> pool) {
        // 軸ごとに欠損を除外して有効人数を数えます。
        var scores = new EnumMap<MlbHittingRadarMetric, Score>(MlbHittingRadarMetric.class);
        for (var axis : MlbHittingRadarMetric.values()) {
            if (!axis.valid(stats)) {
                continue;
            }
            int n = 0;
            long points = 0;
            for (var reference : pool) {
                if (axis.valid(reference)) {
                    n++;
                    points += 1 + Integer.signum(axis.compare(stats, reference));
                }
            }
            // 同値を半分として最後に小数第1位へ丸めます。
            if (n > 0) {
                scores.put(axis, new Score(BigDecimal.valueOf(50 * points)
                        .divide(BigDecimal.valueOf(n), 1, RoundingMode.HALF_UP), n));
            }
        }
        return Map.copyOf(scores);
    }
}
