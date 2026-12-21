package uechi.comparisons.hitting;

import java.util.*;
import uechi.rankings.hitting.MlbHittingStats;

/**
 * 【ソースファイル名】
 * MlbHittingChartData.java
 *
 * 【概要】
 * 年度比較と選手比較の計算結果からグラフ用の値だけを取り出します。
 *
 * 【作成日】2026-12-21
 * 【最終更新日】2026-12-21
 *
 * @author masa
 * @version 1.0
 */
record MlbHittingChartData(List<Integer> years, List<String> labels, List<String> axes,
        List<List<Point>> radar, List<Integer> seriesSlots, Map<String, List<List<Number>>> lines,
        Map<String, List<Number>> bars) {
    record Point(Number score, int population, Number value) {}

    static MlbHittingChartData build(MlbHittingComparisonResult result) {
        // 履歴は同じ選手を一度だけ採用し、元の選択枠を保持します。
        var sides = List.of(result.a(), result.b());
        var slots = new ArrayList<Integer>();
        var labels = new ArrayList<String>();
        var radar = new ArrayList<List<Point>>();
        for (int i = 0; i < sides.size(); i++) {
            var side = sides.get(i);
            if (result.histories().containsKey(side.id()) && (i == 0 || side.id() != result.a().id())) {
                slots.add(i);
            }
            labels.add(side.season() + "年 " + (side.item() == null ? "#" + side.id()
                    : Objects.toString(side.item().fullName(), "#" + side.id())));
            radar.add(result.axes().stream().map(axis -> {
                var score = side.scores().get(axis);
                return new Point(score.percentile(), score.population(), value(axis, side.item().stats()));
            }).toList());
        }
        // 全指標を一括で渡し、指標変更時の通信を省略します。
        Map<String, List<List<Number>>> lines = new LinkedHashMap<>();
        Map<String, List<Number>> bars = new LinkedHashMap<>();
        for (var metric : MlbHittingComparisonMetric.values()) {
            lines.put(metric.name(), slots.stream().map(i -> result.series(sides.get(i).id(), metric)).toList());
            bars.put(metric.name(), result.bars(metric));
        }
        return new MlbHittingChartData(result.years(), labels, result.axes().stream().map(Enum::name).toList(),
                radar, slots, lines, bars);
    }

    private static Number value(MlbHittingRadarMetric axis, MlbHittingStats stats) {
        // 三振回避の実値には反転前の三振率を使用します。
        return switch (axis) {
            case AVG, OBP, SLG -> MlbHittingComparisonMetric.valueOf(axis.name()).value(stats);
            case HR -> (double) stats.homeRuns() / stats.plateAppearances();
            case BB -> (double) stats.baseOnBalls() / stats.plateAppearances();
            case SO -> (double) stats.strikeOuts() / stats.plateAppearances();
            case SB -> (double) stats.stolenBases() / stats.plateAppearances();
        };
    }
}
