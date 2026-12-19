package uechi.rankings.pitching;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import uechi.rankings.pitching.MlbPitchingSeasonData.GameType;
import uechi.rankings.pitching.MlbPitchingSeasonData.Key;

/**
 * 【ソースファイル名】
 * MlbPitchingRankingResultTests.java
 *
 * 【概要】
 * 全指標の比較、検索後の順位、欠損値とページ境界での同順位を検証します。
 *
 * 【作成日】2026-12-19
 * 【最終更新日】2026-12-19
 *
 * @author masa
 * @version 1.0
 */
class MlbPitchingRankingResultTests {
    private final MlbPitchingTeamMembership al = new MlbPitchingTeamMembership(111, "Boston", "BOS", 103, 201, true);
    private final MlbPitchingTeamMembership nl = new MlbPitchingTeamMembership(119, "Los Angeles", "LAD", 104, 203, true);

    private MlbPitchingStats stats(int n) {
        // 各指標の増減を独立した期待順で確認できるよう、分母に固定値を加算します。
        return new MlbPitchingStats(n, n, n, n, n + 1, null, n + 3, MlbPitchingStats.InningsStatus.MATCHED,
                null, null, n, null, n + 1, n, null, n, n, null, n, n, n, n, n, n, n, n, null, n, n);
    }

    private MlbPitchingRankingItem player(long id, MlbPitchingStats stats) {
        // 複数所属の選手と単一所属の選手を混在させます。
        return new MlbPitchingRankingItem(id, "Test " + id, id == 1 ? "山田 太郎" : null, 28, "TWP", "L", "S",
                "Japan", id == 1 ? List.of(al, nl) : List.of(nl), true, stats);
    }

    private MlbPitchingRankingResult rank(List<MlbPitchingRankingItem> players, String query) {
        // 実際のパラメータ検証を通して同じ世代の選手と規定到達者を渡します。
        var values = new LinkedHashMap<String, String[]>();
        values.put("qualification", new String[] {"all"});
        for (String pair : query.split("&")) {
            var kv = pair.split("=");
            values.put(kv[0], new String[] { kv[1] });
        }
        var data = new MlbPitchingSeasonData(new Key(2025, GameType.R), Instant.EPOCH, 2025,
                players, Map.of(111L, al, 119L, nl), List.of());
        return MlbPitchingRankingResult.build(data, MlbPitchingSearchCondition.parse(values, 2025, false), Set.of(1L));
    }

    @ParameterizedTest
    @EnumSource(MlbPitchingMetric.class)
    void comparesAllMetricsAndKeepsMissingLast(MlbPitchingMetric metric) {
        // 昇降順とも同率はID昇順とし、欠損だけ無順位にします。
        var missing = MlbPitchingStats.parse(new tools.jackson.databind.json.JsonMapper().readTree("{}"));
        var players = List.of(player(5, stats(1)), player(2, stats(1)), player(3, stats(0)),
                player(4, stats(2)), player(1, missing));
        String sort = "sort=" + metric.key;
        var desc = rank(players, sort + "&direction=desc").rows();
        var asc = rank(players, sort + "&direction=asc").rows();
        assertEquals(List.of(4L, 2L, 5L, 3L, 1L), desc.stream().map(r -> r.player().playerId()).toList());
        assertEquals(List.of(3L, 2L, 5L, 4L, 1L), asc.stream().map(r -> r.player().playerId()).toList());
        for (var rows : List.of(desc, asc)) {
            assertEquals(Arrays.asList(1, 2, 2, 4, null), rows.stream().map(MlbPitchingRankingResult.Row::rank).toList());
        }
    }

    @Test
    void separatesRoundedTiesForEveryRate() {
        // 全ての率で同じ表示値になる2人を ID とは逆の順に並べ、分数での順位を検証します。
        var players = List.of(player(1, stats(10001)), player(2, stats(10000)));
        for (var metric : MlbPitchingMetric.values()) {
            if (metric.fraction()) {
                var ordered = rank(players, "sort=" + metric.key + "&direction=asc").rows();
                assertEquals(metric.format(players.getFirst().stats()), metric.format(players.getLast().stats()), metric.key);
                assertEquals(2L, ordered.getFirst().player().playerId(), metric.key);
                assertEquals(2, ordered.getLast().rank(), metric.key);
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"all,123456", "started,13", "relieved,23", "starterOnly,1", "relieverOnly,2", "both,3"})
    void distinguishesStartingAndReliefAppearances(String role, String expected) {
        // 純先発、純救援、両方、登板ゼロ、先発数欠損、先発数超過を順番に検査します。
        var mapper = new tools.jackson.databind.json.JsonMapper();
        var players = new ArrayList<MlbPitchingRankingItem>();
        for (String row : List.of("2,2", "2,0", "2,1", "0,0", "2,null", "1,2")) {
            var fields = row.split(",");
            var json = "{\"gamesPlayed\":" + fields[0] + ",\"gamesStarted\":" + fields[1] + "}";
            players.add(player(players.size() + 1, MlbPitchingStats.parse(mapper.readTree(json))));
        }
        var ids = rank(players, "role=" + role).rows().stream().map(r -> r.player().playerId()).toList();
        assertEquals(expected.chars().mapToObj(c -> (long) (c - '0')).toList(), ids);
    }

    @Test
    void convertsInningsWithoutRounding() {
        // アウト数の1差、整数回と端数表記、最大値を境界にして検証します。
        var players = List.of(player(1, stats(297)), player(2, stats(298)), player(3, stats(299)));
        for (String ip : List.of("0", "0.0", "100", "100.0", "100.1", "100.2", "715827882.1")) {
            int expected = switch (ip) {
                case "100.1" -> 2;
                case "100.2" -> 1;
                case "715827882.1" -> 0;
                default -> 3;
            };
            assertEquals(expected, rank(players, "qualification=custom&minIP=" + ip).matched(), ip);
        }
        for (String ip : List.of("-1", "100.3", "100.10", "1e3", "5.", ".1", "+1", " 5.1", "５.１",
                "715827882.2", "9999999999999999999999")) {
            assertThrows(IllegalArgumentException.class, () -> rank(players, "qualification=custom&minIP=" + ip), ip);
        }
    }

    @Test
    void selectsHeaderDirectionAndResetsPage() {
        // 別列の初期方向と同じ列の再選択を全指標で確認します。
        var initial = MlbPitchingSearchCondition.parse(Map.of("page", new String[]{"2"}), 2026, false);
        for (var metric : MlbPitchingMetric.values()) {
            var query = MlbPitchingSearchCondition.parse(Map.of("sort", new String[]{metric.key},
                    "direction", new String[]{"desc"}), 2026, false);
            assertTrue(query.sortUrl(metric).contains("direction=asc"));
            String link = initial.sortUrl(metric);
            assertFalse(link.contains("page="));
            boolean ascending = Set.of("WHIP", "BB/9", "H/9").contains(metric.label);
            assertTrue(link.contains("direction=" + (ascending ? "asc" : "desc")), link);
        }
        var wins = MlbPitchingSearchCondition.parse(Map.of("sort", new String[]{"wins"}), 2026, false);
        assertTrue(wins.sortUrl(MlbPitchingMetric.ERA).contains("direction=asc"));
    }

    @ParameterizedTest
    @ValueSource(ints = {25, 50, 100})
    void keepsTiesAcrossPagesAndClampsHugePages(int size) {
        // 境界の両側で同順位を維持し、上限ページと0件を補正します。
        var players = new ArrayList<MlbPitchingRankingItem>();
        for (int i = 1; i <= size + 2; i++) {
            players.add(player(i, stats(i == size + 1 ? 2 : size + 2 - i)));
        }
        var first = rank(players, "sort=wins&direction=desc&size=" + size);
        var last = rank(players, "sort=wins&direction=desc&size=" + size + "&page=" + Long.MAX_VALUE);
        assertEquals(size, first.rows().size());
        assertEquals(size, first.rows().getLast().rank());
        assertEquals(size, last.rows().getFirst().rank());
        assertEquals(size + 2, last.rows().getLast().rank());
        assertEquals(2, last.page());
        assertEquals(size + 1, last.first());
        assertEquals(size + 2, last.last());
        assertEquals(0, rank(List.of(), "page=2").pages());
    }

    @Test
    void filtersBeforeRankingAndUsesOneMembership() {
        // 移籍前の球団を選択しても選手の年度合算を保持します。
        var players = List.of(player(1, stats(8)), player(2, stats(10)));
        String all = "name=山田太&league=AL&division=201&teamId=111&position=TWP&role=starterOnly&throwSide=S&minAge=28&maxAge=28"
                + "&batSide=L&country=code:Japan&qualification=custom&minIP=3.2&sort=wins&direction=desc&minGames=8";
        var found = rank(players, all).rows();
        assertEquals(1, found.size());
        assertEquals(1, found.getFirst().rank());
        assertSame(players.getFirst(), found.getFirst().player());
        assertEquals(8, found.getFirst().player().stats().wins());
        assertEquals(1, rank(players, "name=ｔＥＳＴ1").matched());
        assertEquals(1, rank(players, "qualification=qualified").matched());
        assertEquals(2, rank(players, "qualification=all").matched());
        for (String excluded : List.of("league=NL&teamId=111", "division=203&teamId=111", "position=P",
                "throwSide=R", "minAge=29", "maxAge=27", "batSide=S", "country=code:USA", "qualification=custom&minIP=4.2",
                "minGames=11", "name=不存在")) {
            assertEquals(0, rank(players, excluded).matched(), excluded);
        }
    }
}
