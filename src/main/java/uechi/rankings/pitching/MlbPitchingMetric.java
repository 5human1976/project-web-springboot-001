package uechi.rankings.pitching;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.function.Function;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;
import uechi.MlbJsonUtils;

/**
 * 【ソースファイル名】
 * MlbPitchingMetric.java
 *
 * 【概要】
 * 投手28項目のAPIキー・表記・値の検証と比較方法を定義します。
 *
 * 【作成日】2026-12-18
 * 【最終更新日】2026-12-22
 *
 * @author masa
 * @version 1.0
 */
public enum MlbPitchingMetric {
    G("gamesPlayed", "G", "登板数", MlbPitchingStats::gamesPlayed),
    GS("gamesStarted", "GS", "先発数", MlbPitchingStats::gamesStarted),
    GF("gamesFinished", "GF", "最終登板数", MlbPitchingStats::gamesFinished),
    W("wins", "W", "勝利", MlbPitchingStats::wins),
    L("losses", "L", "敗戦", MlbPitchingStats::losses),
    W_PERCENT("winPercentage", "W%", "勝率", MlbPitchingStats::winPercentage),
    IP("inningsPitched", "IP", "投球回", MlbPitchingStats::outs),
    ERA("era", "ERA", "防御率", MlbPitchingStats::era),
    WHIP("whip", "WHIP", "1投球回あたりの与四球と被安打", MlbPitchingStats::whip),
    K("strikeOuts", "K", "奪三振", MlbPitchingStats::strikeOuts),
    K_9("strikeoutsPer9Inn", "K/9", "奪三振率", MlbPitchingStats::strikeoutsPer9Inn),
    BB("baseOnBalls", "BB", "与四球", MlbPitchingStats::baseOnBalls),
    IBB("intentionalWalks", "IBB", "敬遠", MlbPitchingStats::intentionalWalks),
    BB_9("walksPer9Inn", "BB/9", "与四球率", MlbPitchingStats::walksPer9Inn),
    H("hits", "H", "被安打", MlbPitchingStats::hits),
    HR("homeRuns", "HR", "被本塁打", MlbPitchingStats::homeRuns),
    H_9("hitsPer9Inn", "H/9", "9回あたりの被安打", MlbPitchingStats::hitsPer9Inn),
    R("runs", "R", "失点", MlbPitchingStats::runs),
    ER("earnedRuns", "ER", "自責点", MlbPitchingStats::earnedRuns),
    SV("saves", "SV", "セーブ", MlbPitchingStats::saves),
    HLD("holds", "HLD", "ホールド", MlbPitchingStats::holds),
    BS("blownSaves", "BS", "セーブ失敗", MlbPitchingStats::blownSaves),
    CG("completeGames", "CG", "完投", MlbPitchingStats::completeGames),
    SHO("shutouts", "SHO", "完封", MlbPitchingStats::shutouts),
    HBP("hitByPitch", "HBP", "与死球", MlbPitchingStats::hitByPitch),
    K_BB("strikeoutWalkRatio", "K/BB", "奪三振と与四球の比", MlbPitchingStats::strikeoutWalkRatio),
    BF("battersFaced", "BF", "対戦打者数", MlbPitchingStats::battersFaced),
    NP("numberOfPitches", "NP", "投球数", MlbPitchingStats::numberOfPitches);

    private static final Pattern DECIMAL = Pattern.compile("(?:[0-9]+(?:\\.[0-9]+)?|\\.[0-9]+)");
    public final String key;
    public final String label;
    public final String description;
    private final Function<MlbPitchingStats, Number> value;

    MlbPitchingMetric(String key, String label, String description, Function<MlbPitchingStats, Number> value) {
        // JSONのキーと成績の参照先を関連付けて登録します。
        this.key = key;
        this.label = label;
        this.description = description;
        this.value = value;
    }

    static MlbPitchingMetric fromKey(String key) {
        // 公開した28個のキーだけを並べ替えに使用します。
        for (var metric : values()) {
            if (metric.key.equals(key)) {
                return metric;
            }
        }
        throw new IllegalArgumentException();
    }

    /**
     * 表示桁に丸める前のグラフ座標を返します。
     * @param stats 年度合算成績
     * @return 描画値、算出できない場合はnull
     */
    public Double chartValue(MlbPitchingStats stats) {
        // 投球回の端数はアウト数から実数の回数に変換します。
        if (!available(stats)) {
            return null;
        }
        if (this == IP) {
            return stats.outs() / 3.0;
        }
        // 率はAPIの丸め済み値を使わず整数比から座標を算出します。
        if (fraction()) {
            var ratio = stats.ratio(this);
            return ratio.numerator().doubleValue() / ratio.denominator().doubleValue();
        }
        return value.apply(stats).doubleValue();
    }

    /**
     * ランキングと比較表で共通の成績表記を返します。
     * @param stats 年度合算成績
     * @return 表示用の成績、未算出の場合はハイフン
     */
    public String format(MlbPitchingStats stats) {
        // 順位比較後の表示段階でだけ丸め、分母ゼロと実値ゼロを区別します。
        if (!available(stats)) {
            return "-";
        }
        if (this == IP) {
            return stats.formatIP();
        }
        if (!fraction()) {
            return value.apply(stats).toString();
        }
        var ratio = stats.ratio(this);
        int scale = this == W_PERCENT ? 3 : 2;
        return new BigDecimal(ratio.numerator())
                .divide(new BigDecimal(ratio.denominator()), scale, RoundingMode.HALF_UP).toPlainString();
    }

    Integer integer(JsonNode node) {
        // 負値や文字列は欠損として処理します。
        Integer n = MlbJsonUtils.getBattingStat(node, key);
        return n != null && n >= 0 ? n : null;
    }

    BigDecimal decimal(JsonNode node) {
        // APIの未定義表記や指数形式を除外し、勝率の上限を確認します。
        JsonNode field = node.path(key);
        if (!field.isString() || field.asString().length() > 32 || !DECIMAL.matcher(field.asString()).matches()) {
            return null;
        }
        BigDecimal n = new BigDecimal(field.asString());
        return this == W_PERCENT && n.compareTo(BigDecimal.ONE) > 0 ? null : n;
    }

    boolean sameValue(MlbPitchingStats left, MlbPitchingStats right) {
        // 規定到達者の再照合では、分数だけでなく提供された率の値も確認します。
        Number a = value.apply(left);
        Number b = value.apply(right);
        return a instanceof BigDecimal x && b instanceof BigDecimal y
                ? x.compareTo(y) == 0 : java.util.Objects.equals(a, b);
    }

    boolean missing(MlbPitchingStats stats) {
        // APIの実測値の有無を分数の算出可否とは区別します。
        return value.apply(stats) == null;
    }

    boolean fraction() {
        // 丸め済みのAPI値と比較用の整数比を分離します。
        return switch (this) {
            case ERA, WHIP, K_9, BB_9, H_9, K_BB, W_PERCENT -> true;
            default -> false;
        };
    }

    /**
     * この指標に順位を付けられるか判定します。
     * @param stats 年度合算成績
     * @return 必要な値が揃い比較可能ならtrue
     */
    public boolean available(MlbPitchingStats stats) {
        // 分数は表示値があっても分母ゼロを除外します。
        return fraction() ? stats.ratio(this) != null : value.apply(stats) != null;
    }

    /**
     * 有効な成績同士を丸めずに比較します。
     * @param left 左側の合算成績
     * @param right 右側の合算成績
     * @return 左側が小さければ負、同値ならゼロ、大きければ正
     */
    public int compareValid(MlbPitchingStats left, MlbPitchingStats right) {
        // 分数と整数値に分けて精度を維持します。
        if (fraction()) {
            return left.ratio(this).compare(right.ratio(this));
        }
        return Integer.compare(value.apply(left).intValue(), value.apply(right).intValue());
    }
}
