package uechi;

import java.util.List;
import java.util.Map;

/**
 * 【ソースファイル名】
 * MlbPostseasonRules.java
 *
 * 【概要】
 * MLBポストシーズンの対応年度とラウンド別の必要勝数を一元管理するクラスです。
 * 年度ごとに大会形式を登録し、通信前の年度検証と勝者判定に使用します。
 *
 * 【作成日】2026-12-01
 * 【最終更新日】2026-12-01
 *
 * @author masa
 * @version 1.0
 */
public final class MlbPostseasonRules {
    private static final Map<String, Integer> COMMON_FORMAT = Map.of("F", 2, "D", 3, "L", 4, "W", 4);
    private static final Map<Integer, Map<String, Integer>> SEASON_FORMATS = Map.of(
            2022, COMMON_FORMAT, 2023, COMMON_FORMAT, 2024, COMMON_FORMAT,
            2025, COMMON_FORMAT, 2026, COMMON_FORMAT);

    private MlbPostseasonRules() {
        // 定義の参照だけに使用し、インスタンスの生成を防止します。
    }

    /**
     * 対応年度を降順の変更不可リストで返します。
     *
     * @return 登録済みの対応年度
     */
    public static List<Integer> supportedSeasons() {
        // 年度別の大会形式に登録された年度を新しい順に返します。
        return SEASON_FORMATS.keySet().stream().sorted(java.util.Comparator.reverseOrder()).toList();
    }

    /**
     * 指定年度の大会形式が登録されているかを返します。
     *
     * @param season 対象年度
     * @return 対応年度の場合はtrue
     */
    public static boolean supports(int season) {
        // 現在年ではなく、明示的に登録された年度で判定します。
        return SEASON_FORMATS.containsKey(season);
    }

    /**
     * 指定年度とラウンドの必要勝数を返します。
     *
     * @param season 対象年度
     * @param gameType APIのラウンドコード
     * @return 必要勝数。未対応の年度またはラウンドの場合は0
     */
    public static int requiredWins(int season, String gameType) {
        // 年度に対応する大会形式を参照し、未知の形式を推測しないようにします。
        return SEASON_FORMATS.getOrDefault(season, Map.of()).getOrDefault(gameType, 0);
    }
}
