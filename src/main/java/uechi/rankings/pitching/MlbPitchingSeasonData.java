package uechi.rankings.pitching;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 【ソースファイル名】
 * MlbPitchingSeasonData.java
 *
 * 【概要】
 * 年度・試合区分ごとの取得結果を規定投球回判定と照合する単位として保持します。
 *
 * 【作成日】2026-12-18
 * 【最終更新日】2026-12-22
 *
 * @author masa
 * @version 1.0
 */
public record MlbPitchingSeasonData(Key key, Instant fetchedAt, int logoReferenceYear,
        List<MlbPitchingRankingItem> items, Map<Long, MlbPitchingTeamMembership> teams, List<String> warnings,
        boolean populationVerified, Set<FetchIssue> issues) {
    public enum FetchIssue { PROFILE, MEMBERSHIP, RECOVERED_IP, STAT_GAP, UNKNOWN }

    public MlbPitchingSeasonData(Key key, Instant fetchedAt, int logoReferenceYear,
            List<MlbPitchingRankingItem> items, Map<Long, MlbPitchingTeamMembership> teams, List<String> warnings) {
        // 旧形式では全ページの照合結果を確認できないため、評価用の完全性を未確認とします。
        this(key, fetchedAt, logoReferenceYear, items, teams, warnings, false, Set.of(FetchIssue.UNKNOWN));
    }

    public enum GameType { R, P }

    public record Key(int season, GameType gameType) {
        public Key {
            // 試合区分を省略した取得と対象外の過去年度を防止します。
            if (season < 2000 || gameType == null) {
                throw new IllegalArgumentException("年度または試合区分が不正です。");
            }
        }
    }

    MlbPitchingSeasonData withoutLogos() {
        // 年替わり後の更新失敗時は年度当時の名称だけを残し、旧判定のロゴを非表示にします。
        var hidden = new java.util.HashMap<Long, MlbPitchingTeamMembership>();
        teams.forEach((id, team) -> hidden.put(id, new MlbPitchingTeamMembership(id, team.name(),
                team.abbreviation(), team.leagueId(), team.divisionId(), false)));
        var players = items.stream().map(item -> new MlbPitchingRankingItem(item.playerId(), item.fullName(),
                item.japaneseName(), item.age(), item.position(), item.batSide(), item.throwSide(), item.country(),
                item.teams().stream().map(team -> hidden.get(team.teamId())).toList(),
                item.membershipsComplete(), item.stats())).toList();
        return new MlbPitchingSeasonData(key, fetchedAt, logoReferenceYear, players, hidden, warnings,
                populationVerified, issues);
    }

    public MlbPitchingSeasonData {
        // 選手、年度別球団情報、補完時の警告を不変にします。
        items = List.copyOf(items);
        teams = Map.copyOf(teams);
        warnings = List.copyOf(warnings);
        issues = Set.copyOf(issues);
    }
}
