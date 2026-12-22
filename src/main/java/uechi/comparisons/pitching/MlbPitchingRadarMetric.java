package uechi.comparisons.pitching;

import uechi.rankings.pitching.MlbPitchingMetric;
import uechi.rankings.pitching.MlbPitchingStats;
import static uechi.comparisons.pitching.MlbPitchingComparisonMetric.hr9;

/**
 * 【ソースファイル名】
 * MlbPitchingRadarMetric.java
 *
 * 【概要】
 * 各軸の数値比較を投手評価の優劣に変換します。
 *
 * 【作成日】2026-12-22
 * 【最終更新日】2026-12-22
 *
 * @author masa
 * @version 1.0
 */
enum MlbPitchingRadarMetric {
    ERA(MlbPitchingMetric.ERA, true),
    K_9(MlbPitchingMetric.K_9, false),
    BB_9(MlbPitchingMetric.BB_9, true),
    H_9(MlbPitchingMetric.H_9, true),
    HR_9(null, true),
    WHIP(MlbPitchingMetric.WHIP, true),
    K_BB(MlbPitchingMetric.K_BB, false);

    private final MlbPitchingMetric base;
    final boolean lowerBetter;

    MlbPitchingRadarMetric(MlbPitchingMetric base, boolean lowerBetter) {
        // 比較元の指標と評価方向を対応付けます。
        this.base = base;
        this.lowerBetter = lowerBetter;
    }

    boolean available(MlbPitchingStats s) {
        // 分母ゼロと欠損を軸ごとに除外します。
        return base == null ? hr9(s) != null : base.available(s);
    }

    int compareQuality(MlbPitchingStats x, MlbPitchingStats y) {
        // 数値の自然順を取得し、低いほど良い軸だけ一度反転します。
        int order = base == null ? hr9(x).compare(hr9(y)) : base.compareValid(x, y);
        return lowerBetter ? -order : order;
    }

    String actual(MlbPitchingStats s) {
        // 評価点に対応する実成績を比較表と同じ書式で表示します。
        return base == null ? MlbPitchingComparisonMetric.HR_9.cell(s).text() : base.format(s);
    }
}
