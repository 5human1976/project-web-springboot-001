package uechi.comparisons.pitching;

import java.time.Year;
import java.time.ZoneId;
import java.util.Map;
import java.util.Set;

/**
 * 【ソースファイル名】
 * MlbPitchingComparisonNavigation.java
 *
 * 【概要】
 * 選手詳細に渡す比較条件を組み立て、検証済みの条件から比較画面への復帰先を生成します。
 *
 * 【作成日】2026-12-23
 * 【最終更新日】2026-12-23
 *
 * @author masa
 * @version 1.0
 */
public final class MlbPitchingComparisonNavigation {
    static final String URL = "/mlb/comparisons/pitching";
    private static final Set<String> KEYS = Set.of("from", "pcmpSeasonA", "pcmpSeasonB",
            "pcmpGameType", "pcmpPlayerA", "pcmpPlayerB");

    private MlbPitchingComparisonNavigation() {}

    static String playerQuery(MlbPitchingComparisonCondition c) {
        // 選択中の両年度と両選手を表示順に保持します。
        return "from=pitchingComparison&pcmpSeasonA=" + c.seasonA() + "&pcmpSeasonB=" + c.seasonB()
                + "&pcmpGameType=" + c.gameType() + "&pcmpPlayerA=" + c.playerA() + "&pcmpPlayerB=" + c.playerB();
    }

    /**
     * 選手詳細の遷移元と比較対象を照合し、比較画面の内部URLを返します。
     * @param params 詳細画面の要求パラメータ
     * @param playerId 詳細画面の選手ID
     * @return 比較条件を復元したURL。不正時は比較初期画面のURL
     */
    public static String returnUrl(Map<String, String[]> params, String playerId) {
        // 条件の欠落や他画面のパラメータ混在、重複指定を一括で拒否します。
        if (!params.keySet().equals(KEYS) || params.values().stream().anyMatch(values -> values == null || values.length != 1)
                || !"pitchingComparison".equals(params.get("from")[0])) {
            return URL;
        }
        try {
            // 年度範囲と同一選手の重複判定を比較実行時と統一します。
            var query = Map.of("seasonA", params.get("pcmpSeasonA"), "seasonB", params.get("pcmpSeasonB"),
                    "gameType", params.get("pcmpGameType"), "playerA", params.get("pcmpPlayerA"),
                    "playerB", params.get("pcmpPlayerB"));
            int current = Year.now(ZoneId.of("Asia/Tokyo")).getValue();
            var c = MlbPitchingComparisonCondition.parse(query, current).selected();
            long id = Long.parseLong(playerId);
            if (c == null || (c.playerA() != id && c.playerB() != id)) {
                return URL;
            }
            // 検証した数値と区分だけでアプリ内の復帰先を生成します。
            return URL + "?seasonA=" + c.seasonA() + "&seasonB=" + c.seasonB() + "&gameType=" + c.gameType()
                    + "&playerA=" + c.playerA() + "&playerB=" + c.playerB();
        } catch (IllegalArgumentException ex) {
            // 不正な条件を破棄して初期画面での再選択を案内します。
            return URL;
        }
    }
}
