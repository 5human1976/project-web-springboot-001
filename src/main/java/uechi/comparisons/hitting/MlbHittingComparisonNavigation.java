package uechi.comparisons.hitting;

import java.util.Map;
import java.util.Set;

import uechi.rankings.hitting.MlbHittingSeasonData.GameType;

/**
 * 【ソースファイル名】
 * MlbHittingComparisonNavigation.java
 *
 * 【概要】
 * 選手詳細に渡す比較条件を組み立て、検証済みの条件から比較画面への復帰先を生成します。
 *
 * 【作成日】2026-12-22
 * 【最終更新日】2026-12-22
 *
 * @author masa
 * @version 1.0
 */
public final class MlbHittingComparisonNavigation {
    static final String URL = "/mlb/comparisons/hitting";
    private static final Set<String> KEYS = Set.of("from", "cmpSeasonA", "cmpSeasonB",
            "cmpGameType", "cmpPlayerA", "cmpPlayerB");

    private MlbHittingComparisonNavigation() {}

    static String detailQuery(MlbHittingComparisonCondition c) {
        // 選択中の両年度と両選手を表示順に保持します。
        return "from=hittingComparison&cmpSeasonA=" + c.seasonA() + "&cmpSeasonB=" + c.seasonB()
                + "&cmpGameType=" + c.gameType() + "&cmpPlayerA=" + c.playerA() + "&cmpPlayerB=" + c.playerB();
    }

    /**
     * 選手詳細の遷移元と比較対象を照合し、比較画面の内部URLを返します。
     * @param params 詳細画面の要求パラメータ
     * @param playerId 詳細画面の選手ID
     * @return 比較条件を復元したURL。不正時は比較初期画面のURL
     */
    public static String returnUrl(Map<String, String[]> params, String playerId) {
        // 条件の欠落や他画面のパラメータ混在、重複指定を一括で拒否します。
        if (!params.keySet().equals(KEYS) || params.values().stream().anyMatch(values -> values.length != 1)
                || !"hittingComparison".equals(params.get("from")[0])) {
            return URL;
        }
        try {
            // 年度範囲と同一選手の重複判定を比較実行時と統一します。
            var c = new MlbHittingComparisonCondition(Math.toIntExact(number(params, "cmpSeasonA")),
                    Math.toIntExact(number(params, "cmpSeasonB")), GameType.valueOf(params.get("cmpGameType")[0]),
                    number(params, "cmpPlayerA"), number(params, "cmpPlayerB"));
            if (!Long.toString(c.playerA()).equals(playerId) && !Long.toString(c.playerB()).equals(playerId)) {
                return URL;
            }
            return URL + "?seasonA=" + c.seasonA() + "&seasonB=" + c.seasonB() + "&gameType=" + c.gameType()
                    + "&playerA=" + c.playerA() + "&playerB=" + c.playerB();
        } catch (IllegalArgumentException | ArithmeticException ex) {
            // 不正値を復帰先に含めず、比較画面で再選択できるようにします。
            return URL;
        }
    }

    private static long number(Map<String, String[]> params, String key) {
        // 符号や空白を含まない正の整数だけを採用します。
        String value = params.get(key)[0];
        if (!value.matches("[1-9][0-9]{0,18}")) {
            throw new IllegalArgumentException();
        }
        return Long.parseLong(value);
    }
}
