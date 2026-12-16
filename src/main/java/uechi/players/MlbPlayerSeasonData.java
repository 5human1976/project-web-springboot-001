package uechi.players;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 【ソースファイル名】
 * MlbPlayerSeasonData.java
 *
 * 【概要】
 * 取得した年度の選手一覧と検索候補を変更不能な状態で保持します。
 *
 * 【作成日】2026-12-15
 * 【最終更新日】2026-12-15
 *
 * @author masa
 * @version 1.0
 */
public record MlbPlayerSeasonData(int season, Instant fetchedAt, List<MlbPlayerListItem> players,
        List<String> warnings, boolean complete, int logoReferenceYear, Options options) {

    public MlbPlayerSeasonData {
        // キャッシュ公開後に選手一覧や警告が変化しないようにします。
        players = List.copyOf(players);
        warnings = List.copyOf(warnings);
    }

    MlbPlayerSeasonData withoutLogos() {
        // 基準年度が異なる旧データでは球団名だけを安全に表示できるようにします。
        var safe = players.stream().map(p -> new MlbPlayerListItem(p.playerId(), p.fullName(),
                p.japaneseName(), p.birthDate(), p.age(), p.primaryPosition(), p.playedPositions(),
                p.batSide(), p.pitchHand(), p.heightCm(), p.weightKg(), p.birthCountry(),
                p.memberships().stream().map(m -> new MlbPlayerTeamMembership(m.teamId(),
                        m.teamName(), m.abbreviation(), m.leagueId(), m.divisionId(), m.jerseyNumbers(),
                        m.playedPositions(), m.firstPlayedDate(), m.lastPlayedDate(), false,
                        m.provisionalNumbers())).toList())).toList();
        return new MlbPlayerSeasonData(season, fetchedAt, safe, warnings, complete, logoReferenceYear, options);
    }

    /** 年度別球団情報を検索候補として保持します。 */
    public record TeamOption(long id, String name, String abbreviation, Integer leagueId, Integer divisionId) {}

    /** 絞り込み前の全選手から作成した選択肢を保持します。 */
    public record Options(List<TeamOption> teams, List<String> primaryPositions,
            List<String> playedPositions, Map<String, String> countries) {
        public Options {
            // 選択肢の順序を保ち、国・地域のキーと表示名にnullを許可しません。
            teams = List.copyOf(teams);
            primaryPositions = List.copyOf(primaryPositions);
            playedPositions = List.copyOf(playedPositions);
            var copy = new LinkedHashMap<>(countries);
            copy.forEach((key, value) -> {
                java.util.Objects.requireNonNull(key);
                java.util.Objects.requireNonNull(value);
            });
            countries = Collections.unmodifiableMap(copy);
        }
    }
}
