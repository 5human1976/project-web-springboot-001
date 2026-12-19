package uechi.rankings.pitching;

import java.util.List;

/**
 * 【ソースファイル名】
 * MlbPitchingRankingItem.java
 *
 * 【概要】
 * 一人の投手の年度合算成績と対象区分で出場した球団を保持します。
 *
 * 【作成日】2026-12-18
 * 【最終更新日】2026-12-18
 *
 * @author masa
 * @version 1.0
 */
public record MlbPitchingRankingItem(long playerId, String fullName, String japaneseName, Integer age,
        String position, String batSide, String throwSide, String country, List<MlbPitchingTeamMembership> teams,
        boolean membershipsComplete, MlbPitchingStats stats) {
    public MlbPitchingRankingItem {
        // キャッシュ利用側から所属を変更できないようにします。
        teams = List.copyOf(teams);
    }
}
