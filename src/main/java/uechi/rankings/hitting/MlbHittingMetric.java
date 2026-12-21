package uechi.rankings.hitting;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.function.Function;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;
import uechi.MlbJsonUtils;

/**
 * 【ソースファイル名】
 * MlbHittingMetric.java
 *
 * 【概要】
 * 打撃24項目のAPIキー・表記・値の検証と比較方法を定義します。
 *
 * 【作成日】2026-12-17
 * 【最終更新日】2026-12-21
 *
 * @author masa
 * @version 1.0
 */
public enum MlbHittingMetric {
    G("gamesPlayed", "G", "試合数", MlbHittingStats::gamesPlayed),
    PA("plateAppearances", "PA", "打席", MlbHittingStats::plateAppearances),
    AB("atBats", "AB", "打数", MlbHittingStats::atBats),
    AVG("avg", "AVG", "打率", MlbHittingStats::avg),
    H("hits", "H", "安打", MlbHittingStats::hits),
    DOUBLES("doubles", "2B", "二塁打", MlbHittingStats::doubles),
    TRIPLES("triples", "3B", "三塁打", MlbHittingStats::triples),
    HR("homeRuns", "HR", "本塁打", MlbHittingStats::homeRuns),
    RBI("rbi", "RBI", "打点", MlbHittingStats::rbi),
    R("runs", "R", "得点", MlbHittingStats::runs),
    SB("stolenBases", "SB", "盗塁", MlbHittingStats::stolenBases),
    CS("caughtStealing", "CS", "盗塁死", MlbHittingStats::caughtStealing),
    SB_PERCENT("stolenBasePercentage", "SB%", "盗塁成功率", MlbHittingStats::stolenBasePercentage),
    BB("baseOnBalls", "BB", "四球", MlbHittingStats::baseOnBalls),
    IBB("intentionalWalks", "IBB", "敬遠", MlbHittingStats::intentionalWalks),
    SO("strikeOuts", "SO", "三振", MlbHittingStats::strikeOuts),
    HBP("hitByPitch", "HBP", "死球", MlbHittingStats::hitByPitch),
    OBP("obp", "OBP", "出塁率", MlbHittingStats::obp),
    SLG("slg", "SLG", "長打率", MlbHittingStats::slg),
    OPS("ops", "OPS", "出塁率と長打率の和", MlbHittingStats::ops),
    TB("totalBases", "TB", "塁打", MlbHittingStats::totalBases),
    GIDP("groundIntoDoublePlay", "GIDP", "併殺打", MlbHittingStats::groundIntoDoublePlay),
    SF("sacFlies", "SF", "犠飛", MlbHittingStats::sacFlies),
    SH("sacBunts", "SH", "犠打", MlbHittingStats::sacBunts);

    private static final Pattern DECIMAL = Pattern.compile("(?:[0-9]+(?:\\.[0-9]+)?|\\.[0-9]+)");
    public final String key;
    public final String label;
    public final String description;
    private final Function<MlbHittingStats, Number> value;

    MlbHittingMetric(String key, String label, String description, Function<MlbHittingStats, Number> value) {
        // JSONのキーと成績の参照先を対応付けます。
        this.key = key;
        this.label = label;
        this.description = description;
        this.value = value;
    }

    static MlbHittingMetric fromKey(String key) {
        // 公開した24個のキーだけを並べ替えに使用します。
        for (var metric : values()) {
            if (metric.key.equals(key)) {
                return metric;
            }
        }
        throw new IllegalArgumentException();
    }

    /**
     * 成績を指標ごとの表示形式に整えます。
     * @param stats 打撃成績
     * @return 表示値または算出不能を示すハイフン
     */
    public String format(MlbHittingStats stats) {
        // 順位比較後の表示段階でだけ丸め、分母ゼロと実値ゼロを区別します。
        if (!available(stats)) {
            return "-";
        }
        if (!fraction() && this != OPS) {
            return value.apply(stats).toString();
        }
        BigDecimal number = stats.ops();
        if (fraction()) {
            var ratio = stats.ratio(this);
            number = new BigDecimal(ratio.numerator()).divide(new BigDecimal(ratio.denominator()), 3, RoundingMode.HALF_UP);
        }
        if (this == SB_PERCENT) {
            return number.movePointRight(2).toPlainString() + "%";
        }
        return number.setScale(3, RoundingMode.HALF_UP).toPlainString().replaceFirst("^0[.]", ".");
    }

    Integer integer(JsonNode node) {
        // 件数に負値や文字列が届いた場合は欠損として扱います。
        Integer n = MlbJsonUtils.getBattingStat(node, key);
        return n != null && n >= 0 ? n : null;
    }

    BigDecimal decimal(JsonNode node) {
        // 未試行の.---や指数形式などを数値化せず、指標の上限も確認します。
        JsonNode field = node.path(key);
        if (!field.isString() || !DECIMAL.matcher(field.asString()).matches()) {
            return null;
        }
        BigDecimal n = new BigDecimal(field.asString());
        int max = this == OPS ? 5 : this == SLG ? 4 : 1;
        return n.compareTo(BigDecimal.valueOf(max)) <= 0 ? n : null;
    }

    boolean sameValue(MlbHittingStats left, MlbHittingStats right) {
        // 規定到達者の再照合では、分数だけでなく提供された率の値も確認します。
        Number a = value.apply(left);
        Number b = value.apply(right);
        return a instanceof BigDecimal x && b instanceof BigDecimal y
                ? x.compareTo(y) == 0 : java.util.Objects.equals(a, b);
    }

    boolean missing(MlbHittingStats stats) {
        // APIの実測値の有無を分数の算出可否とは区別します。
        return value.apply(stats) == null;
    }

    private boolean fraction() {
        // OPSは打数がゼロでもAPIの数値を優先します。
        return this == AVG || this == OBP || this == SLG || this == SB_PERCENT;
    }

    /**
     * この指標に順位を付けられるか判定します。
     * @param stats 年度合算成績
     * @return 必要な値が揃い比較可能ならtrue
     */
    public boolean available(MlbHittingStats stats) {
        // 分数は表示値があっても分母ゼロを除外します。
        return fraction() ? stats.ratio(this) != null : value.apply(stats) != null;
    }

    /**
     * 有効な成績同士を丸めずに比較します。
     * @param left 左側の合算成績
     * @param right 右側の合算成績
     * @return 左側が小さければ負、同値ならゼロ、大きければ正
     */
    public int compareValid(MlbHittingStats left, MlbHittingStats right) {
        // 分数、API提供のOPS、整数値に分けて精度を維持します。
        if (fraction()) {
            return left.ratio(this).compare(right.ratio(this));
        }
        if (this == OPS) {
            return left.ops().compareTo(right.ops());
        }
        return Integer.compare(value.apply(left).intValue(), value.apply(right).intValue());
    }
}
