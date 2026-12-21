package uechi.comparisons.hitting;

import uechi.rankings.hitting.MlbHittingSeasonData.GameType;

/**
 * 【ソースファイル名】
 * MlbHittingComparisonCondition.java
 *
 * 【概要】
 * 比較する選手と年度の組を検証し、共通の試合区分を保持します。
 *
 * 【作成日】2026-12-21
 * 【最終更新日】2026-12-21
 *
 * @author masa
 * @version 1.0
 */
record MlbHittingComparisonCondition(int seasonA, int seasonB, GameType gameType, long playerA, long playerB) {
    MlbHittingComparisonCondition {
        // 同じ選手でも年度が異なる組み合わせを許可します。
        int current = java.time.Year.now(java.time.ZoneId.of("Asia/Tokyo")).getValue();
        if (seasonA < 2000 || seasonB < 2000 || seasonA > current || seasonB > current || gameType == null
                || playerA <= 0 || playerB <= 0 || (playerA == playerB && seasonA == seasonB)) {
            throw new IllegalArgumentException("比較対象が不正です。");
        }
    }
}
