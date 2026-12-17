package uechi.rankings.hitting;

import java.util.List;

/**
 * 【ソースファイル名】
 * MlbHittingRankingItem.java
 *
 * 【概要】
 * 一人の打者の年度合算成績と対象区分で出場した球団を保持します。
 *
 * 【作成日】2026-12-17
 * 【最終更新日】2026-12-17
 *
 * @author masa
 * @version 1.0
 */
public record MlbHittingRankingItem(long playerId, String fullName, String japaneseName, Integer age,
        String position, String batSide, String country, List<MlbHittingTeamMembership> teams,
        boolean membershipsComplete, MlbHittingStats stats) {
    public MlbHittingRankingItem {
        // キャッシュ利用側から所属を変更できないようにします。
        teams = List.copyOf(teams);
    }
}
