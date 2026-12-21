package uechi.comparisons.hitting;

import java.math.BigDecimal;
import java.math.RoundingMode;
import uechi.rankings.hitting.MlbHittingMetric;
import uechi.rankings.hitting.MlbHittingStats;

/**
 * 【ソースファイル名】
 * MlbHittingComparisonMetric.java
 *
 * 【概要】
 * 年度推移と横棒比較の8指標を欠損可能な数値に変換します。
 *
 * 【作成日】2026-12-21
 * 【最終更新日】2026-12-21
 *
 * @author masa
 * @version 1.0
 */
enum MlbHittingComparisonMetric {
    AVG, HR, RBI, OPS, OBP, SLG, SB, H;

    Number value(MlbHittingStats stats) {
        // 分母と材料の検証をランキングと共有し、欠損を維持します。
        if (stats == null || !MlbHittingMetric.valueOf(name()).available(stats)) {
            return null;
        }
        return switch (this) {
            case HR -> stats.homeRuns();
            case RBI -> stats.rbi();
            case SB -> stats.stolenBases();
            case H -> stats.hits();
            case OPS -> stats.ops();
            case AVG -> ratio(stats.hits(), stats.atBats());
            case SLG -> ratio(stats.totalBases(), stats.atBats());
            case OBP -> ratio((long) stats.hits() + stats.baseOnBalls() + stats.hitByPitch(),
                    (long) stats.atBats() + stats.baseOnBalls() + stats.hitByPitch() + stats.sacFlies());
        };
    }

    private BigDecimal ratio(long numerator, long denominator) {
        // 表示用の率を小数第3位で統一します。
        return BigDecimal.valueOf(numerator).divide(BigDecimal.valueOf(denominator), 3, RoundingMode.HALF_UP);
    }
}
