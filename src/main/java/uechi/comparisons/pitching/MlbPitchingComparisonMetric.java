package uechi.comparisons.pitching;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.util.List;
import uechi.rankings.pitching.MlbPitchingMetric;
import uechi.rankings.pitching.MlbPitchingStats;

/**
 * 【ソースファイル名】
 * MlbPitchingComparisonMetric.java
 *
 * 【概要】
 * 年度推移と横棒の実績値を生成し、描画座標と表示ラベルを区別します。
 *
 * 【作成日】2026-12-22
 * 【最終更新日】2026-12-22
 *
 * @author masa
 * @version 1.0
 */
enum MlbPitchingComparisonMetric {
    ERA, W, L, IP, K, BB, WHIP, K_9, BB_9, HR_9, SV, HLD;

    static final List<MlbPitchingComparisonMetric> BARS = List.of(ERA, WHIP, W, K, IP, K_9, BB_9, HR_9);
    final MlbPitchingMetric base;
    final String label;

    MlbPitchingComparisonMetric() {
        // HR/9だけを比較専用とし、他の表示名はランキングと共有します。
        base = name().equals("HR_9") ? null : MlbPitchingMetric.valueOf(name());
        label = base == null ? "HR/9" : base.label;
    }

    enum ValueState { VALID, MISSING, UNDEFINED, NO_APPEARANCE, FAILED }

    record Cell(Double value, String text, Integer outs, ValueState state) {
        static Cell empty(ValueState state) {
            // 未算出の座標はゼロに置換せず、理由を保持します。
            return new Cell(null, "-", null, state);
        }
    }

    record Fraction(BigInteger numerator, BigInteger denominator) {
        int compare(Fraction other) {
            // 表示丸め前の整数比を交差乗算で比較します。
            return numerator.multiply(other.denominator).compareTo(other.numerator.multiply(denominator));
        }
    }

    static Fraction hr9(MlbPitchingStats s) {
        // 被本塁打を拡張してから9回相当の27アウトに換算します。
        return s.homeRuns() == null || s.outs() == null || s.outs() == 0 ? null
                : new Fraction(BigInteger.valueOf(s.homeRuns()).multiply(BigInteger.valueOf(27)),
                        BigInteger.valueOf(s.outs()));
    }

    Cell cell(MlbPitchingStats s) {
        // HR/9はAPI提供値との丸め差を避けるため表示時だけ四捨五入します。
        if (this == HR_9) {
            var ratio = hr9(s);
            if (ratio != null) {
                String text = new BigDecimal(ratio.numerator()).divide(new BigDecimal(ratio.denominator()),
                        2, RoundingMode.HALF_UP).toPlainString();
                return new Cell(ratio.numerator().doubleValue() / ratio.denominator().doubleValue(),
                        text, null, ValueState.VALID);
            }
        } else if (base.available(s)) {
            return new Cell(base.chartValue(s), base.format(s), this == IP ? s.outs() : null, ValueState.VALID);
        }
        // アウト数ゼロによる算出不能を単なる項目欠損と分離します。
        boolean rate = this == ERA || this == WHIP || this == K_9 || this == BB_9 || this == HR_9;
        return Cell.empty(rate && Integer.valueOf(0).equals(s.outs()) ? ValueState.UNDEFINED : ValueState.MISSING);
    }
}
