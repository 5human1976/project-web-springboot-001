package uechi.comparisons.hitting;

import java.time.Duration;
import java.util.*;
import uechi.rankings.hitting.*;
import uechi.rankings.hitting.MlbHittingRankingCache.*;
import uechi.rankings.hitting.MlbHittingSeasonData.GameType;
import uechi.comparisons.hitting.MlbHittingComparisonResult.*;
import uechi.comparisons.hitting.MlbHittingHistoryService.Deadline;

/**
 * 【ソースファイル名】
 * MlbHittingComparisonService.java
 *
 * 【概要】
 * 年度ごとの合算成績と規定判定を照合し、選手単位の履歴を統合します。
 *
 * 【作成日】2026-12-21
 * 【最終更新日】2026-12-22
 *
 * @author masa
 * @version 1.0
 */
@org.springframework.stereotype.Service
class MlbHittingComparisonService {
    private final MlbHittingRankingService rankings;
    private final MlbHittingHistoryService history;
    private final MlbHittingHistoryCache cache;
    private final MlbHittingRadarService radar;

    MlbHittingComparisonService(MlbHittingRankingService rankings, MlbHittingHistoryService history,
            MlbHittingHistoryCache cache, MlbHittingRadarService radar) {
        // 年度成績と個人履歴の取得先を分離します。
        this.rankings = rankings;
        this.history = history;
        this.cache = cache;
        this.radar = radar;
    }

    Map<Integer, Result> candidates(int seasonA, int seasonB, GameType type) {
        // 未選択時は年度ごとの候補だけを取得し、規定判定と個人履歴の通信を省略します。
        var deadline = Deadline.after(Duration.ofSeconds(120));
        Map<Integer, Result> results = new LinkedHashMap<>();
        for (int year : List.of(seasonA, seasonB)) {
            results.computeIfAbsent(year, key -> season(key, type, deadline, false));
        }
        return Map.copyOf(results);
    }

    MlbHittingComparisonResult compare(MlbHittingComparisonCondition c) {
        // 同年度の比較では規定判定を含む同じ取得結果を共有します。
        var deadline = Deadline.after(Duration.ofSeconds(120));
        List<String> warnings = new ArrayList<>();
        var first = season(c.seasonA(), c.gameType(), deadline, true);
        var second = c.seasonA() == c.seasonB() ? first : season(c.seasonB(), c.gameType(), deadline, true);
        var a = side(c.seasonA(), c.playerA(), first, warnings);
        var b = side(c.seasonB(), c.playerB(), second, warnings);
        var axes = Arrays.stream(MlbHittingRadarMetric.values())
                .filter(axis -> a.scores().containsKey(axis) && b.scores().containsKey(axis)).toList();
        if (axes.size() < 3) {
            warnings.add("共通の評価軸が3つ未満です。");
        }
        // 年度側で確認できた選手だけを取得し、同一選手の両年度を一つの履歴へ反映します。
        Map<Long, Map<Integer, MlbHittingStats>> histories = new LinkedHashMap<>();
        TreeSet<Integer> years = new TreeSet<>();
        for (var side : List.of(a, b)) {
            if (side.item() == null) {
                continue;
            }
            var values = histories.computeIfAbsent(side.id(), id -> {
                try {
                    var result = cache.load(new MlbHittingHistoryCache.Key(id, c.gameType()), deadline,
                            () -> history.fetch(id, c.gameType(), deadline));
                    result.warnings().forEach(message -> warnings.add(id + " " + message));
                    return new TreeMap<>(result.years());
                } catch (IllegalStateException e) {
                    warnings.add(id + " 履歴の取得期限を超過しました。");
                    return new TreeMap<>();
                }
            });
            var stats = side.item().stats();
            var old = values.put(side.season(), stats);
            if (!stats.equals(old)) {
                warnings.add(side.season() + "年 " + side.id() + " の推移には年度合算成績を使用します。");
            }
            years.addAll(values.keySet());
        }
        // 欠落年は年度軸だけに含め、値は未設定のままにします。
        histories.replaceAll((id, values) -> Map.copyOf(values));
        List<Integer> range = years.isEmpty() ? List.of()
                : java.util.stream.IntStream.rangeClosed(years.first(), years.last()).boxed().toList();
        var rows = Arrays.stream(MlbHittingMetric.values())
                .map(m -> new Row(m, display(m, a), display(m, b))).toList();
        return new MlbHittingComparisonResult(c, a, b, axes, rows, range,
                Collections.unmodifiableMap(histories), warnings.stream().distinct().toList(),
                first.data() == null ? List.of() : first.data().items(),
                second.data() == null ? List.of() : second.data().items());
    }

    private Result season(int year, GameType type, Deadline deadline, boolean qualified) {
        // 候補と比較のそれぞれで年度をまたいで取得期限を共有します。
        try {
            deadline.remaining();
            var result = rankings.loadForComparison(year, type, qualified, deadline.end());
            deadline.remaining();
            return result;
        } catch (IllegalStateException e) {
            return new Result(State.UNAVAILABLE, null, null, "年度成績を取得できません。");
        }
    }

    private Side side(int year, long id, Result result, List<String> warnings) {
        // 各年度で所属、規定判定、基準集団を独立して選択します。
        String prefix = year + "年 ";
        if (result.notice() != null) {
            warnings.add(prefix + result.notice());
        }
        var data = result.data();
        if (data == null) {
            warnings.add(prefix + "成績を取得できません。");
            return new Side(year, id, null, result.state(), null, Map.of());
        }
        data.warnings().forEach(w -> warnings.add(prefix + w));
        var item = data.items().stream().filter(i -> i.playerId() == id).findFirst().orElse(null);
        var ids = result.qualifiedIds();
        if (item == null) {
            warnings.add(prefix + id + " は対象外です。");
        }
        if (ids == null || ids.isEmpty()) {
            warnings.add(prefix + (ids == null ? "規定判定を取得できません。" : "基準集団が空です。"));
        }
        var pool = ids == null ? List.<MlbHittingStats>of() : data.items().stream()
                .filter(i -> ids.contains(i.playerId())).map(MlbHittingRankingItem::stats).toList();
        return new Side(year, id, item, result.state(), ids == null ? null : ids.contains(id),
                item == null ? Map.of() : radar.evaluate(item.stats(), pool));
    }

    private String display(MlbHittingMetric metric, Side side) {
        // 未取得の年度をハイフンで示します。
        return side.item() == null ? "-" : metric.format(side.item().stats());
    }
}
