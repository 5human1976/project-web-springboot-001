package uechi.comparisons.pitching;

import java.time.Year;
import java.time.ZoneId;
import java.util.Map;
import java.util.Set;
import uechi.rankings.pitching.MlbPitchingSeasonData.GameType;

/**
 * 【ソースファイル名】
 * MlbPitchingComparisonCondition.java
 *
 * 【概要】
 * 共通区分と年度別の投手IDを検証し、比較対象の組を保持します。
 *
 * 【作成日】2026-12-22
 * 【最終更新日】2026-12-22
 *
 * @author masa
 * @version 1.0
 */
record MlbPitchingComparisonCondition(int seasonA, int seasonB, GameType gameType, long playerA, long playerB) {
    private static final Set<String> KEYS = Set.of("seasonA", "seasonB", "gameType", "playerA", "playerB");

    MlbPitchingComparisonCondition {
        // 同じ投手でも異なる年度の比較を許可します。
        int current = Year.now(ZoneId.of("Asia/Tokyo")).getValue();
        if (gameType == null || playerA <= 0 || playerB <= 0 || seasonA < 2000 || seasonB < 2000
                || seasonA > current || seasonB > current || (playerA == playerB && seasonA == seasonB)) {
            throw new IllegalArgumentException("比較条件が不正です。");
        }
    }

    record Selection(int seasonA, int seasonB, GameType gameType, Long playerA, Long playerB) {
        MlbPitchingComparisonCondition selected() {
            // 選択途中は履歴取得を開始しないようにします。
            return playerA == null || playerB == null ? null
                    : new MlbPitchingComparisonCondition(seasonA, seasonB, gameType, playerA, playerB);
        }
    }

    static Selection parse(Map<String, String[]> query, int current) {
        // 未知の条件と複数指定を通信開始前に拒否します。
        query.forEach((key, values) -> {
            if (!KEYS.contains(key) || values == null || values.length != 1 || values[0] == null) {
                throw new IllegalArgumentException();
            }
        });
        var selection = new Selection(year(query.get("seasonA"), current), year(query.get("seasonB"), current),
                query.containsKey("gameType") ? GameType.valueOf(query.get("gameType")[0]) : GameType.R,
                id(query.get("playerA")), id(query.get("playerB")));
        // 両枠が確定済みなら同一年度の重複も検証します。
        selection.selected();
        return selection;
    }

    private static int year(String[] values, int current) {
        // 省略時だけ日本時間の当年を使用します。
        if (values == null) {
            return current;
        }
        if (!values[0].matches("[0-9]{4}")) {
            throw new IllegalArgumentException();
        }
        int year = Integer.parseInt(values[0]);
        if (year < 2000 || year > current) {
            throw new IllegalArgumentException();
        }
        return year;
    }

    private static Long id(String[] values) {
        // 未選択と正の整数以外の入力を区別します。
        if (values == null || values[0].isEmpty()) {
            return null;
        }
        if (!values[0].matches("[0-9]{1,19}")) {
            throw new IllegalArgumentException();
        }
        long id = Long.parseLong(values[0]);
        if (id <= 0) {
            throw new IllegalArgumentException();
        }
        return id;
    }

    MlbPitchingComparisonCondition swapped() {
        // 年度と選手を一組にして交換します。
        return new MlbPitchingComparisonCondition(seasonB, seasonA, gameType, playerB, playerA);
    }
}
