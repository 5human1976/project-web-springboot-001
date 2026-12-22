package uechi.comparisons.pitching;

import java.math.BigDecimal;
import java.util.*;
import java.util.stream.IntStream;
import uechi.rankings.pitching.MlbPitchingStats;
import uechi.comparisons.pitching.MlbPitchingComparisonMetric.*;
import uechi.comparisons.pitching.MlbPitchingComparisonResult.*;
import uechi.comparisons.pitching.MlbPitchingHistoryCache.HistoryResult;
import uechi.comparisons.pitching.MlbPitchingRadarService.*;

/**
 * 【ソースファイル名】
 * MlbPitchingChartData.java
 *
 * 【概要】
 * 年度合算成績を優先した表示専用の系列と、共通評価軸・実績比較値を構築します。
 *
 * 【作成日】2026-12-22
 * 【最終更新日】2026-12-22
 *
 * @author masa
 * @version 1.0
 */
record MlbPitchingChartData(List<Integer> years, List<Label> labels, List<MlbPitchingRadarMetric> axes,
        List<RadarSeries> radar, List<LineSeries> lines, List<Bar> bars) {
    record Label(String slot, String id, String name, int season, MlbPitchingRole role, Quality quality) {}
    record Point(BigDecimal score, int population, String actual, Set<Reason> reasons) {}
    record RadarSeries(String slot, List<Point> points) {}
    record LineSeries(String id, String name, Quality quality, Map<MlbPitchingComparisonMetric, List<Cell>> metrics) {}
    record Bar(MlbPitchingComparisonMetric metric, Cell a, Cell b) {}

    static MlbPitchingChartData build(Side a, Side b, Map<Long, HistoryResult> histories) {
        // 両方で評価可能な軸だけを同じ順序で描画します。
        var sides = List.of(a, b);
        var labels = List.of(label("A", a), label("B", b));
        var axes = Arrays.stream(MlbPitchingRadarMetric.values())
                .filter(m -> sides.stream().allMatch(s -> axis(s, m).block() == Block.NONE)).toList();
        var radar = axes.size() < 3 ? List.<RadarSeries>of()
                : List.of(series("A", a, axes), series("B", b, axes));

        // 未登板年も含む連続した年軸を各系列に共有します。
        var range = new TreeSet<>(List.of(a.season(), b.season()));
        for (var result : histories.values()) {
            if (result.data() != null) {
                range.addAll(result.data().seasons().keySet());
                range.addAll(result.data().invalidYears());
            }
        }
        var years = IntStream.rangeClosed(range.first(), range.last()).boxed().toList();
        var lines = new ArrayList<LineSeries>();
        for (var side : a.playerId() == b.playerId() ? List.of(a) : sides) {
            lines.add(line(side, sides, histories.get(side.playerId()), years));
        }
        var bars = MlbPitchingComparisonMetric.BARS.stream()
                .map(m -> new Bar(m, selected(a, m), selected(b, m))).toList();
        return new MlbPitchingChartData(years, labels, axes, radar, List.copyOf(lines), bars);
    }

    private static Label label(String slot, Side s) {
        // IDはブラウザーで整数精度を失わないよう文字列にします。
        return new Label(slot, Long.toString(s.playerId()), name(s), s.season(), s.role(), s.quality());
    }

    private static String name(Side s) {
        // プロフィールが欠けている場合も投手を識別できるようにします。
        if (s.item() == null) {
            return Long.toString(s.playerId());
        }
        return Objects.requireNonNullElse(s.item().fullName(),
                Objects.requireNonNullElse(s.item().japaneseName(), Long.toString(s.playerId())));
    }

    private static Axis axis(Side side, MlbPitchingRadarMetric metric) {
        // 宣言順に並ぶ全軸の評価明細から取得します。
        return side.evaluation().axes().get(metric.ordinal());
    }

    private static RadarSeries series(String slot, Side side, List<MlbPitchingRadarMetric> axes) {
        // 投手単位と軸単位の理由を重複させず実績と対応付けます。
        return new RadarSeries(slot, axes.stream().map(metric -> {
            Axis axis = axis(side, metric);
            var reasons = new HashSet<>(side.evaluation().pitcherReasons());
            reasons.addAll(axis.axisReasons());
            return new Point(axis.score(), axis.population(), metric.actual(side.item().stats()), Set.copyOf(reasons));
        }).toList());
    }

    private static Cell selected(Side side, MlbPitchingComparisonMetric metric) {
        // 取得失敗の場合は過去の履歴値で代替しないようにします。
        if (side.item() != null) {
            return metric.cell(side.item().stats());
        }
        var coverage = side.quality().coverage();
        return Cell.empty(coverage == Coverage.COMPLETE || coverage == Coverage.EMPTY
                ? ValueState.NO_APPEARANCE : ValueState.FAILED);
    }

    private static LineSeries line(Side side, List<Side> sides, HistoryResult result, List<Integer> years) {
        // 未選択年の履歴と対象年度の上書き先を分離し、共有Mapは読み取りだけに限定します。
        var history = result == null ? null : result.data();
        Map<Integer, MlbPitchingStats> display = new HashMap<>();
        Map<Integer, ValueState> gaps = new HashMap<>();
        if (history != null) {
            display.putAll(history.seasons());
            history.invalidYears().forEach(y -> gaps.put(y, ValueState.MISSING));
        }
        for (var target : sides) {
            if (side.playerId() == target.playerId()) {
                if (target.item() != null) {
                    display.put(target.season(), target.item().stats());
                } else {
                    display.remove(target.season());
                    gaps.put(target.season(), selected(target, MlbPitchingComparisonMetric.ERA).state());
                }
            }
        }

        // 欠落年も同じ配列位置に残し、指標切替用の全系列を準備します。
        var defaultGap = history == null ? ValueState.FAILED : ValueState.NO_APPEARANCE;
        var values = new EnumMap<MlbPitchingComparisonMetric, List<Cell>>(MlbPitchingComparisonMetric.class);
        for (var metric : MlbPitchingComparisonMetric.values()) {
            values.put(metric, years.stream().map(year -> display.containsKey(year)
                    ? metric.cell(display.get(year)) : Cell.empty(gaps.getOrDefault(year, defaultGap))).toList());
        }
        return new LineSeries(Long.toString(side.playerId()), name(side),
                result == null ? Quality.unavailable() : result.quality(), Collections.unmodifiableMap(values));
    }
}
