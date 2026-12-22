package uechi.comparisons.pitching;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.*;
import org.springframework.stereotype.Service;
import uechi.rankings.pitching.*;
import uechi.comparisons.pitching.MlbPitchingComparisonResult.Quality;
import uechi.comparisons.pitching.MlbPitchingComparisonResult.Coverage;

/**
 * 【ソースファイル名】
 * MlbPitchingRadarService.java
 *
 * 【概要】
 * 年度・区分・役割別に基準集団を抽出し、軸別の中央百分位と参考理由を算出します。
 *
 * 【作成日】2026-12-22
 * 【最終更新日】2026-12-22
 *
 * @author masa
 * @version 1.0
 */
@Service
class MlbPitchingRadarService {
    enum Reason { POSTSEASON, BELOW_MIN, OUT_UNKNOWN, SMALL_POOL }
    enum Block { NONE, UNKNOWN_ROLE, UNVERIFIED, NO_VALUE, TOO_FEW }

    record Axis(MlbPitchingRadarMetric metric, int population, long numerator, Set<Reason> axisReasons, Block block) {
        BigDecimal score() {
            // 百分位は整数の分子と人数で保持し、グラフ出力時にだけ小数化します。
            return block == Block.NONE ? BigDecimal.valueOf(numerator)
                    .divide(BigDecimal.valueOf(population), MathContext.DECIMAL128) : null;
        }
    }

    record Evaluation(Set<Reason> pitcherReasons, List<Axis> axes) {
        Evaluation {
            // 統計上の理由と評価明細を取得品質から独立させます。
            pitcherReasons = Set.copyOf(pitcherReasons);
            axes = List.copyOf(axes);
        }
    }

    Evaluation evaluate(MlbPitchingRankingItem target, MlbPitchingSeasonData data, Quality quality) {
        // 集団が確認できない場合でも評価できなかった理由を明細に残します。
        var reasons = EnumSet.noneOf(Reason.class);
        var stats = target == null ? null : target.stats();
        var role = stats == null ? MlbPitchingRole.UNKNOWN : role(stats);
        if (data != null && data.key().gameType() == MlbPitchingSeasonData.GameType.P) {
            reasons.add(Reason.POSTSEASON);
        }
        if (stats != null && stats.outs() == null) {
            reasons.add(Reason.OUT_UNKNOWN);
        }
        if (data == null || !data.populationVerified() || quality.coverage() != Coverage.COMPLETE
                || role == MlbPitchingRole.UNKNOWN) {
            Block blocked = target != null && role == MlbPitchingRole.UNKNOWN ? Block.UNKNOWN_ROLE : Block.UNVERIFIED;
            return new Evaluation(reasons, Arrays.stream(MlbPitchingRadarMetric.values())
                    .map(axis -> new Axis(axis, -1, 0, Set.of(), blocked)).toList());
        }

        // 各年度のAllから対象役割の最低回到達者だけを抽出します。
        int min = role.minimumOuts(data.key().season(), data.key().gameType()).orElseThrow();
        if (stats.outs() != null && stats.outs() < min) {
            reasons.add(Reason.BELOW_MIN);
        }
        var pool = data.items().stream().map(MlbPitchingRankingItem::stats)
                .filter(s -> role(s) == role && s.outs() != null && s.outs() >= min).toList();
        return new Evaluation(reasons, Arrays.stream(MlbPitchingRadarMetric.values())
                .map(axis -> score(axis, stats, pool)).toList());
    }

    private static MlbPitchingRole role(MlbPitchingStats stats) {
        // 年度合算の登板数から分類します。
        return MlbPitchingRole.of(stats.gamesPlayed(), stats.gamesStarted());
    }

    private Axis score(MlbPitchingRadarMetric axis, MlbPitchingStats target, List<MlbPitchingStats> pool) {
        // 対象値が欠損している場合も軸の有効人数を数えます。
        boolean available = axis.available(target);
        int n = 0, lower = 0, equal = 0;
        for (var other : pool) {
            if (!axis.available(other)) {
                continue;
            }
            n++;
            if (available) {
                int order = axis.compareQuality(target, other);
                if (order > 0) {
                    lower++;
                } else if (order == 0) {
                    equal++;
                }
            }
        }
        // 低評価人数と同値人数から中央百分位の分子を算出します。
        Block block = !available ? Block.NO_VALUE : n < 10 ? Block.TOO_FEW : Block.NONE;
        return new Axis(axis, n, 50L * (2L * lower + equal),
                n >= 10 && n < 30 ? Set.of(Reason.SMALL_POOL) : Set.of(), block);
    }
}
