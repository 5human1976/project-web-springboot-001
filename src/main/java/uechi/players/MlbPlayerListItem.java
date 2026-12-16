package uechi.players;

import java.time.LocalDate;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 【ソースファイル名】
 * MlbPlayerListItem.java
 *
 * 【概要】
 * 年度末の選手情報と実際に出場した全所属球団を選手IDごとに保持します。
 *
 * 【作成日】2026-12-15
 * 【最終更新日】2026-12-15
 *
 * @author masa
 * @version 1.0
 */
public record MlbPlayerListItem(long playerId, String fullName, String japaneseName,
        LocalDate birthDate, Integer age, String primaryPosition, Set<String> playedPositions,
        String batSide, String pitchHand, Integer heightCm, Integer weightKg,
        String birthCountry, List<MlbPlayerTeamMembership> memberships) {

    public MlbPlayerListItem {
        // 表示順を維持したまま出場位置と所属一覧を固定します。
        playedPositions = ordered(playedPositions);
        memberships = List.copyOf(memberships);
    }

    static Set<String> ordered(Set<String> values) {
        // null要素を拒否し、呼び出し元での後続の変更から保護します。
        return Collections.unmodifiableSet(new LinkedHashSet<>(List.copyOf(values)));
    }
}
