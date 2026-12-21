package uechi.rankings.hitting;

import java.math.BigDecimal;
import java.math.BigInteger;

import tools.jackson.databind.JsonNode;

import static uechi.rankings.hitting.MlbHittingMetric.*;

/**
 * 【ソースファイル名】
 * MlbHittingStats.java
 *
 * 【概要】
 * 打撃成績の実値と未取得値を区別し、比較に必要な分数を整数精度で求めます。
 *
 * 【作成日】2026-12-17
 * 【最終更新日】2026-12-21
 *
 * @author masa
 * @version 1.0
 */
public record MlbHittingStats(
        Integer gamesPlayed, Integer plateAppearances, Integer atBats,
        BigDecimal avg, Integer hits, Integer doubles,
        Integer triples, Integer homeRuns, Integer rbi,
        Integer runs, Integer stolenBases, Integer caughtStealing,
        BigDecimal stolenBasePercentage, Integer baseOnBalls, Integer intentionalWalks,
        Integer strikeOuts, Integer hitByPitch, BigDecimal obp,
        BigDecimal slg, BigDecimal ops, Integer totalBases,
        Integer groundIntoDoublePlay, Integer sacFlies, Integer sacBunts) {
    /**
     * 打撃成績の各項目を解析し、欠損と実値ゼロを区別します。
     * @param node 打撃成績のstat要素
     * @return 年度別の打撃成績
     */
    public static MlbHittingStats parse(JsonNode node) {
        // 指標定義のキーと型に従い、APIの率も丸め直さず保持します。
        return new MlbHittingStats(
                G.integer(node), PA.integer(node), AB.integer(node), AVG.decimal(node),
                H.integer(node), DOUBLES.integer(node), TRIPLES.integer(node), HR.integer(node),
                RBI.integer(node), R.integer(node), SB.integer(node), CS.integer(node),
                SB_PERCENT.decimal(node), BB.integer(node), IBB.integer(node), SO.integer(node),
                HBP.integer(node), OBP.decimal(node), SLG.decimal(node), OPS.decimal(node),
                TB.integer(node), GIDP.integer(node), SF.integer(node), SH.integer(node));
    }

    boolean sameValues(MlbHittingStats other) {
        // APIが小数末尾のゼロを省略した場合でも成績の数値で世代を照合します。
        for (var metric : MlbHittingMetric.values()) {
            if (!metric.sameValue(this, other)) {
                return false;
            }
        }
        return true;
    }

    boolean incomplete() {
        // 盗塁を試みていないときの未定義値は正常な応答として区別します。
        for (var metric : MlbHittingMetric.values()) {
            if (metric == SB_PERCENT && Integer.valueOf(0).equals(stolenBases)
                    && Integer.valueOf(0).equals(caughtStealing)) {
                continue;
            }
            if (metric.missing(this)) {
                return true;
            }
        }
        return false;
    }

    record Ratio(BigInteger numerator, BigInteger denominator) {
        int compare(Ratio other) {
            // 丸めによる同順位と乗算の桁あふれを防止します。
            return numerator.multiply(other.denominator).compareTo(other.numerator.multiply(denominator));
        }
    }

    Ratio ratio(MlbHittingMetric metric) {
        // 加算の前に各項を拡張し、打席数とは独立に必要な分母だけを検証します。
        return switch (metric) {
            case AVG -> divide(sum(hits), sum(atBats));
            case OBP -> divide(sum(hits, baseOnBalls, hitByPitch), sum(atBats, baseOnBalls, hitByPitch, sacFlies));
            case SLG -> divide(sum(totalBases), sum(atBats));
            case SB_PERCENT -> divide(sum(stolenBases), sum(stolenBases, caughtStealing));
            default -> throw new IllegalArgumentException("分数比較の対象外です。");
        };
    }

    private static BigInteger sum(Integer... parts) {
        // 一項でも欠けている場合は算出不能とします。
        BigInteger total = BigInteger.ZERO;
        for (Integer part : parts) {
            if (part == null) {
                return null;
            }
            total = total.add(BigInteger.valueOf(part));
        }
        return total;
    }

    private static Ratio divide(BigInteger n, BigInteger d) {
        // 分母が正のときだけ実値ゼロを含む有効な比率を作成します。
        return n == null || d == null || d.signum() <= 0 ? null : new Ratio(n, d);
    }
}
