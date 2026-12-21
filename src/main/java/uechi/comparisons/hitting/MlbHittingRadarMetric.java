package uechi.comparisons.hitting;

import java.math.BigInteger;
import uechi.rankings.hitting.MlbHittingMetric;
import uechi.rankings.hitting.MlbHittingStats;

/**
 * 【ソースファイル名】
 * MlbHittingRadarMetric.java
 *
 * 【概要】
 * 打撃の特徴を比較する7軸と評価方向を定義します。
 *
 * 【作成日】2026-12-21
 * 【最終更新日】2026-12-21
 *
 * @author masa
 * @version 1.0
 */
enum MlbHittingRadarMetric {
    AVG, SLG, OBP, HR, BB, SO, SB;

    private Integer count(MlbHittingStats stats) {
        // 打席数を分母とする軸の分子を選択します。
        return switch (this) {
            case HR -> stats.homeRuns();
            case BB -> stats.baseOnBalls();
            case SO -> stats.strikeOuts();
            case SB -> stats.stolenBases();
            default -> throw new IllegalStateException();
        };
    }

    boolean valid(MlbHittingStats stats) {
        // 打率などの算出条件をランキングと統一します。
        return switch (this) {
            case AVG, SLG, OBP -> MlbHittingMetric.valueOf(name()).available(stats);
            default -> count(stats) != null && stats.plateAppearances() != null && stats.plateAppearances() > 0;
        };
    }

    int compare(MlbHittingStats a, MlbHittingStats b) {
        // 交差乗算で丸めを避け、三振率だけ評価方向を反転します。
        if (this == AVG || this == SLG || this == OBP) {
            return MlbHittingMetric.valueOf(name()).compareValid(a, b);
        }
        int order = BigInteger.valueOf(count(a)).multiply(BigInteger.valueOf(b.plateAppearances()))
                .compareTo(BigInteger.valueOf(count(b)).multiply(BigInteger.valueOf(a.plateAppearances())));
        return this == SO ? -order : order;
    }
}
