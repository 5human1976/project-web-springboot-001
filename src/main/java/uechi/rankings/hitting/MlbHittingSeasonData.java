package uechi.rankings.hitting;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 【ソースファイル名】
 * MlbHittingSeasonData.java
 *
 * 【概要】
 * 年度・試合区分ごとの取得結果を規定打席判定と照合する単位として保持します。
 *
 * 【作成日】2026-12-17
 * 【最終更新日】2026-12-17
 *
 * @author masa
 * @version 1.0
 */
public record MlbHittingSeasonData(Key key, Instant fetchedAt, int logoReferenceYear,
        List<MlbHittingRankingItem> items, Map<Long, MlbHittingTeamMembership> teams, List<String> warnings) {
    public enum GameType { R, P }

    public record Key(int season, GameType gameType) {
        public Key {
            // 試合区分を省略した取得と対象外の過去年度を防止します。
            if (season < 2000 || gameType == null) {
                throw new IllegalArgumentException("年度または試合区分が不正です。");
            }
        }
    }

    MlbHittingSeasonData withoutLogos() {
        // 年替わり後の更新失敗時は年度当時の名称だけを残し、旧判定のロゴを非表示にします。
        var hidden = new java.util.HashMap<Long, MlbHittingTeamMembership>();
        teams.forEach((id, team) -> hidden.put(id, new MlbHittingTeamMembership(id, team.name(),
                team.abbreviation(), team.leagueId(), team.divisionId(), false)));
        var players = items.stream().map(item -> new MlbHittingRankingItem(item.playerId(), item.fullName(),
                item.japaneseName(), item.age(), item.position(), item.batSide(), item.country(),
                item.teams().stream().map(team -> hidden.get(team.teamId())).toList(),
                item.membershipsComplete(), item.stats())).toList();
        return new MlbHittingSeasonData(key, fetchedAt, logoReferenceYear, players, hidden, warnings);
    }

    public MlbHittingSeasonData {
        // 選手、年度別球団情報、補完時の警告を不変にします。
        items = List.copyOf(items);
        teams = Map.copyOf(teams);
        warnings = List.copyOf(warnings);
    }
}
