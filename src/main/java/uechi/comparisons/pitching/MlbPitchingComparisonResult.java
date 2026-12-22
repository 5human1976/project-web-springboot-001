package uechi.comparisons.pitching;

import java.time.Instant;
import java.util.*;
import uechi.rankings.pitching.*;
import uechi.rankings.pitching.MlbPitchingRankingCache.State;
import uechi.comparisons.pitching.MlbPitchingRadarService.Evaluation;

/**
 * 【ソースファイル名】
 * MlbPitchingComparisonResult.java
 *
 * 【概要】
 * 両枠の取得品質、評価明細、グラフと年度合算成績の比較表を保持します。
 *
 * 【作成日】2026-12-22
 * 【最終更新日】2026-12-22
 *
 * @author masa
 * @version 1.0
 */
record MlbPitchingComparisonResult(MlbPitchingComparisonCondition condition, Side a, Side b,
        List<Row> rows, MlbPitchingChartData charts, List<Notice> notices) {
    enum Coverage { COMPLETE, INCOMPLETE, EMPTY, UNKNOWN }
    enum DataReason { PROFILE, MEMBERSHIP, STATS_PARTIAL, RECOVERED_IP, OLD_CACHE,
        UPDATE_FAILED, FETCH_FAILED, HISTORY_GAP }

    record Notice(String code, String scope, String message) {}
    record Row(String label, String a, String b) {}

    record Quality(State state, Coverage coverage, Instant fetchedAt, Set<DataReason> reasons) {
        Quality {
            // 取得理由を共有先から変更できないようにします。
            reasons = Set.copyOf(reasons);
        }

        static Quality unavailable() {
            // 正常な空データと取得不能を区別します。
            return new Quality(State.UNAVAILABLE, Coverage.UNKNOWN, null, Set.of(DataReason.FETCH_FAILED));
        }

        static Quality annual(MlbPitchingRankingCache.Result result) {
            // 警告文の内容には依存せず、取得時の記録と更新状態を参照します。
            var data = result.data();
            if (data == null || result.state() == State.UNAVAILABLE) {
                return unavailable();
            }
            var reasons = EnumSet.noneOf(DataReason.class);
            for (var issue : data.issues()) {
                reasons.add(switch (issue) {
                    case PROFILE -> DataReason.PROFILE;
                    case MEMBERSHIP -> DataReason.MEMBERSHIP;
                    case RECOVERED_IP -> DataReason.RECOVERED_IP;
                    case STAT_GAP, UNKNOWN -> DataReason.STATS_PARTIAL;
                });
            }
            if (result.state() == State.STALE || result.notice() != null) {
                reasons.add(DataReason.OLD_CACHE);
                reasons.add(DataReason.UPDATE_FAILED);
            }
            // 個別の欠損だけでは全ページの検証結果を取り消さないようにします。
            Coverage coverage = data.items().isEmpty() && data.populationVerified() ? Coverage.EMPTY : Coverage.COMPLETE;
            if (!data.populationVerified()) {
                reasons.add(DataReason.STATS_PARTIAL);
                coverage = data.issues().contains(MlbPitchingSeasonData.FetchIssue.UNKNOWN)
                        ? Coverage.UNKNOWN : Coverage.INCOMPLETE;
            }
            return new Quality(result.state(), coverage, data.fetchedAt(), reasons);
        }
    }

    record Side(int season, long playerId, List<MlbPitchingRankingItem> candidates, MlbPitchingRankingItem item,
            Quality quality, MlbPitchingRole role, Evaluation evaluation) {
        Side {
            // 候補と比較対象を同じ世代で保持します。
            candidates = List.copyOf(candidates);
        }

        String format(MlbPitchingMetric metric) {
            // 成績のない側も表の行を維持します。
            return item == null ? "-" : metric.format(item.stats());
        }
    }

    MlbPitchingComparisonResult {
        // 画面に渡す比較行と警告を確定します。
        rows = List.copyOf(rows);
        notices = List.copyOf(notices);
    }

    static MlbPitchingComparisonResult of(MlbPitchingComparisonCondition c, Side a, Side b,
            MlbPitchingChartData charts, List<Notice> notices) {
        // 既存ランキングと同じ宣言順で28項目を表示します。
        var rows = Arrays.stream(MlbPitchingMetric.values())
                .map(m -> new Row(m.label, a.format(m), b.format(m))).toList();
        return new MlbPitchingComparisonResult(c, a, b, rows, charts, notices);
    }
}
