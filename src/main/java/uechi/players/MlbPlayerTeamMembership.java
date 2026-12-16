package uechi.players;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/**
 * 【ソースファイル名】
 * MlbPlayerTeamMembership.java
 *
 * 【概要】
 * 球団ごとの出場位置と背番号の根拠、現行ロゴの使用可否を保持します。
 *
 * 【作成日】2026-12-15
 * 【最終更新日】2026-12-15
 *
 * @author masa
 * @version 1.0
 */
public record MlbPlayerTeamMembership(long teamId, String teamName, String abbreviation,
        Integer leagueId, Integer divisionId, List<String> jerseyNumbers,
        Set<String> playedPositions, LocalDate firstPlayedDate, LocalDate lastPlayedDate,
        boolean logoEligible, Set<String> provisionalNumbers) {

    public MlbPlayerTeamMembership {
        // 確認済み番号と参考番号を同じ一覧に保持し、番号ごとに根拠を区別します。
        jerseyNumbers = List.copyOf(jerseyNumbers);
        provisionalNumbers = MlbPlayerListItem.ordered(provisionalNumbers);
        playedPositions = MlbPlayerListItem.ordered(playedPositions);
        if (!jerseyNumbers.containsAll(provisionalNumbers)) {
            throw new IllegalArgumentException("参考番号が背番号一覧にありません。");
        }
    }

    /**
     * 登録履歴だけに基づく番号が含まれるかを返します。
     * @return 参考番号がある場合はtrue
     */
    public boolean numbersProvisional() {
        // 番号別の根拠から球団単位の注意表示の要否を判定します。
        return !provisionalNumbers.isEmpty();
    }
}
