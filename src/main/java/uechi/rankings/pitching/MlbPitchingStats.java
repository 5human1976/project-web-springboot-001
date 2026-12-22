package uechi.rankings.pitching;

import static uechi.rankings.pitching.MlbPitchingMetric.*;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;
import uechi.MlbJsonUtils;

/**
 * 【ソースファイル名】
 * MlbPitchingStats.java
 *
 * 【概要】
 * 投手成績の実値と未取得値を区別し、比較に必要な分数を整数精度で求めます。
 *
 * 【作成日】2026-12-18
 * 【最終更新日】2026-12-22
 *
 * @author masa
 * @version 1.0
 */
public record MlbPitchingStats(
        Integer gamesPlayed, Integer gamesStarted, Integer gamesFinished, Integer wins, Integer losses,
        BigDecimal winPercentage, Integer outs, InningsStatus inningsStatus, BigDecimal era, BigDecimal whip,
        Integer strikeOuts, BigDecimal strikeoutsPer9Inn, Integer baseOnBalls, Integer intentionalWalks,
        BigDecimal walksPer9Inn, Integer hits, Integer homeRuns, BigDecimal hitsPer9Inn, Integer runs,
        Integer earnedRuns, Integer saves, Integer holds, Integer blownSaves, Integer completeGames,
        Integer shutouts, Integer hitByPitch, BigDecimal strikeoutWalkRatio, Integer battersFaced,
        Integer numberOfPitches) {

    private static final Pattern API_IP = Pattern.compile("[0-9]{1,10}[.][012]");

    /** IPとOUTが一致した状態と、補完・矛盾・両方欠損を区別します。 */
    public enum InningsStatus { MATCHED, RECOVERED, CONFLICT, MISSING }

    /**
     * 年度合算行から投球回の整合性を確認し、利用可能な投手成績を取り出します。
     * @param node 投手成績のstatノード
     * @return 年度成績と投球回の検証結果
     */
    public static MlbPitchingStats parse(JsonNode node) {
        // IPの端数をアウトに変換し、整数OUTと矛盾する場合は両方を無効にします。
        var ip = node.path(IP.key);
        Integer converted = ip.isString() ? parseOuts(ip.asString()) : null;
        Integer outs = MlbJsonUtils.getBattingStat(node, "outs");
        InningsStatus status;
        if (outs == null || outs < 0) {
            outs = converted;
            status = outs == null ? InningsStatus.MISSING : InningsStatus.RECOVERED;
        } else if (converted == null) {
            status = InningsStatus.RECOVERED;
        } else if (!outs.equals(converted)) {
            outs = null;
            status = InningsStatus.CONFLICT;
        } else {
            status = InningsStatus.MATCHED;
        }

        // 投球回が不明でも勝敗や奪三振など独立した成績を保持します。
        return new MlbPitchingStats(G.integer(node), GS.integer(node), GF.integer(node),
                W.integer(node), L.integer(node), W_PERCENT.decimal(node), outs, status,
                ERA.decimal(node), WHIP.decimal(node), K.integer(node), K_9.decimal(node),
                BB.integer(node), IBB.integer(node), BB_9.decimal(node), H.integer(node),
                HR.integer(node), H_9.decimal(node), R.integer(node), ER.integer(node),
                SV.integer(node), HLD.integer(node), BS.integer(node), CG.integer(node),
                SHO.integer(node), HBP.integer(node), K_BB.decimal(node), BF.integer(node), NP.integer(node));
    }

    static Integer parseOuts(String ip) {
        // APIの投球回は整数部と0～2の端数に限定し、longで換算して範囲を検査します。
        if (ip == null || !API_IP.matcher(ip).matches()) {
            return null;
        }
        long outs = Long.parseLong(ip.substring(0, ip.length() - 2)) * 3 + (ip.charAt(ip.length() - 1) - '0');
        return outs <= Integer.MAX_VALUE ? (int) outs : null;
    }

    String formatIP() {
        // 3アウトを1回とし、残りのアウト数を小数点の右に表示します。
        return outs == null ? "-" : (outs / 3) + "." + (outs % 3);
    }

    boolean sameValues(MlbPitchingStats other) {
        // APIが小数末尾のゼロを省略した場合でも成績の数値で世代を照合します。
        for (var metric : MlbPitchingMetric.values()) {
            if (!metric.sameValue(this, other)) {
                return false;
            }
        }
        return true;
    }

    boolean incomplete() {
        // 分母ゼロによる正常な未算出と、必要な整数やAPI提供率の欠損を区別します。
        for (var metric : MlbPitchingMetric.values()) {
            if (metric.missing(this) && (!metric.fraction() || metric.available(this))) {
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

    Ratio ratio(MlbPitchingMetric metric) {
        // 整数の加算・乗算より前にBigIntegerへ変換し、投球回を使う率はアウト単位で計算します。
        return switch (metric) {
            case ERA -> scaled(sum(earnedRuns), 27, sum(outs));
            case K_9 -> scaled(sum(strikeOuts), 27, sum(outs));
            case BB_9 -> scaled(sum(baseOnBalls), 27, sum(outs));
            case H_9 -> scaled(sum(hits), 27, sum(outs));
            case WHIP -> scaled(sum(baseOnBalls, hits), 3, sum(outs));
            case K_BB -> scaled(sum(strikeOuts), 1, sum(baseOnBalls));
            case W_PERCENT -> scaled(sum(wins), 1, sum(wins, losses));
            default -> throw new IllegalArgumentException("分数比較の対象外です。");
        };
    }

    private static Ratio scaled(BigInteger count, int factor, BigInteger denominator) {
        // 分子の拡張後に換算係数を適用し、未算出と正常な0を区別します。
        if (count == null || denominator == null || denominator.signum() <= 0) {
            return null;
        }
        return new Ratio(count.multiply(BigInteger.valueOf(factor)), denominator);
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
}
