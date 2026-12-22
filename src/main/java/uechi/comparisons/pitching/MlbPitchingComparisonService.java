package uechi.comparisons.pitching;

import java.time.Duration;
import java.util.*;
import org.springframework.stereotype.Service;
import uechi.rankings.pitching.*;
import uechi.rankings.pitching.MlbPitchingRankingCache.Result;
import uechi.rankings.pitching.MlbPitchingRankingCache.State;
import uechi.rankings.pitching.MlbPitchingSeasonData.GameType;
import uechi.comparisons.pitching.MlbPitchingComparisonResult.*;
import uechi.comparisons.pitching.MlbPitchingHistoryCache.*;

/**
 * 【ソースファイル名】
 * MlbPitchingComparisonService.java
 *
 * 【概要】
 * 年度ごとの候補と評価集団を共有し、比較全体の取得時間を管理します。
 *
 * 【作成日】2026-12-22
 * 【最終更新日】2026-12-22
 *
 * @author masa
 * @version 1.0
 */
@Service
class MlbPitchingComparisonService {
    private final MlbPitchingRankingService rankings;
    private final MlbPitchingHistoryService history;
    private final MlbPitchingRadarService radar;

    MlbPitchingComparisonService(MlbPitchingRankingService rankings, MlbPitchingHistoryService history,
            MlbPitchingRadarService radar) {
        // 年度取得・選手履歴・評価の担当を注入します。
        this.rankings = rankings;
        this.history = history;
        this.radar = radar;
    }

    record Deadline(long endNanos) {
        static Deadline start() {
            // 処理開始時に単調時計で終了時刻を固定します。
            return new Deadline(System.nanoTime() + Duration.ofSeconds(120).toNanos());
        }

        boolean expired() {
            // 通信期限と実行スレッドの中断を確認します。
            return endNanos - System.nanoTime() <= 0 || Thread.currentThread().isInterrupted();
        }

        long remaining() {
            // 待機時間を処理全体の残り時間に制限します。
            long left = endNanos - System.nanoTime();
            if (left <= 0 || Thread.currentThread().isInterrupted()) {
                throw new IllegalStateException("投手比較の取得期限超過または中断");
            }
            return left;
        }
    }

    Map<Integer, Result> candidates(int a, int b, GameType type) {
        // 候補表示では履歴を取得せず年度合算データだけを返します。
        return seasons(a, b, type, Deadline.start());
    }

    private Map<Integer, Result> seasons(int a, int b, GameType type, Deadline d) {
        // 同年度は同じ世代を共有し、片側の失敗を他方から隔離します。
        Map<Integer, Result> years = new LinkedHashMap<>();
        for (int year : List.of(a, b)) {
            if (!years.containsKey(year)) {
                try {
                    d.remaining();
                    years.put(year, rankings.loadForComparison(year, type, d.endNanos()));
                } catch (IllegalStateException ex) {
                    years.put(year, new Result(State.UNAVAILABLE, null, null, "年度成績を取得できません。"));
                }
            }
        }
        return Map.copyOf(years);
    }

    MlbPitchingComparisonResult compare(MlbPitchingComparisonCondition c) {
        // 候補と実績を同じ年度結果から抽出します。
        var d = Deadline.start();
        var years = seasons(c.seasonA(), c.seasonB(), c.gameType(), d);
        List<Notice> notices = new ArrayList<>();
        years.forEach((year, result) -> {
            if (result.notice() != null || result.state() == State.STALE) {
                notices.add(new Notice("ANNUAL", year.toString(), result.data() == null
                        ? "年度成績を取得できません。" : "更新に失敗したため以前の年度成績を表示します。"));
            }
            if (result.data() != null) {
                result.data().warnings().forEach(w -> notices.add(new Notice("DATA", year.toString(), w)));
            }
        });
        var a = side(c.seasonA(), c.playerA(), years.get(c.seasonA()));
        var b = side(c.seasonB(), c.playerB(), years.get(c.seasonB()));

        // 有効な選手だけを対象とし、同一投手の異年度比較では履歴を一度だけ取得します。
        Map<Long, HistoryResult> histories = new LinkedHashMap<>();
        for (var side : List.of(a, b)) {
            if (side.item() == null || histories.containsKey(side.playerId())) {
                continue;
            }
            HistoryResult result;
            try {
                d.remaining();
                result = history.load(side.playerId(), c.gameType(), d);
            } catch (IllegalStateException ex) {
                result = HistoryResult.of(null, true);
            }
            histories.put(side.playerId(), result);
            if (result.data() != null) {
                notices.addAll(result.data().notices());
            }
            if (result.data() == null || result.quality().reasons().contains(DataReason.UPDATE_FAILED)) {
                notices.add(new Notice("HISTORY", Long.toString(side.playerId()), result.data() == null
                        ? "年度履歴を取得できません。" : "更新に失敗したため以前の履歴を表示します。"));
            }
        }
        return MlbPitchingComparisonResult.of(c, a, b, MlbPitchingChartData.build(a, b, histories), notices);
    }

    private Side side(int season, long player, Result result) {
        // 主ポジションにかかわらず投手成績がある選手を採用します。
        var data = result.data();
        List<MlbPitchingRankingItem> items = data == null ? List.of() : data.items();
        var item = items.stream().filter(i -> i.playerId() == player).findFirst().orElse(null);
        var role = item == null ? MlbPitchingRole.UNKNOWN
                : MlbPitchingRole.of(item.stats().gamesPlayed(), item.stats().gamesStarted());
        var quality = Quality.annual(result);
        return new Side(season, player, items, item, quality, role, radar.evaluate(item, data, quality));
    }
}
