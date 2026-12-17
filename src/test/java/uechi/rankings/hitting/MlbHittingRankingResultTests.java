package uechi.rankings.hitting;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import uechi.rankings.hitting.MlbHittingSeasonData.GameType;
import uechi.rankings.hitting.MlbHittingSeasonData.Key;

/**
 * 【ソースファイル名】
 * MlbHittingRankingResultTests.java
 *
 * 【概要】
 * 全指標の比較、検索後の順位、欠損値とページ境界での同順位を検証します。
 *
 * 【作成日】2026-12-17
 * 【最終更新日】2026-12-17
 *
 * @author masa
 * @version 1.0
 */
class MlbHittingRankingResultTests {
    private final MlbHittingTeamMembership al = new MlbHittingTeamMembership(111, "Boston", "BOS", 103, 201, true);
    private final MlbHittingTeamMembership nl = new MlbHittingTeamMembership(119, "Los Angeles", "LAD", 104, 203, true);

    private MlbHittingStats stats(int n) {
        // 各指標の増減を独立した期待順で確認できるよう、分母に固定値を加算します。
        return new MlbHittingStats(n, n, n + 4, null, n, n, n, n, n, n, n, n + 1, null,
                n, n, n, n, null, null, BigDecimal.valueOf(n, 2), n, n, n, n);
    }

    private MlbHittingRankingItem player(long id, MlbHittingStats stats) {
        // 複数所属の選手と単一所属の選手を混在させます。
        return new MlbHittingRankingItem(id, "Test " + id, id == 1 ? "山田 太郎" : null, 28, "DH", "L",
                "Japan", id == 1 ? List.of(al, nl) : List.of(nl), true, stats);
    }

    private MlbHittingRankingResult rank(List<MlbHittingRankingItem> players, String query) {
        // 実際のパラメータ検証を通して同じ世代の選手と規定到達者を渡します。
        var values = new LinkedHashMap<String, String[]>();
        for (String pair : query.split("&")) {
            var kv = pair.split("=");
            values.put(kv[0], new String[] { kv[1] });
        }
        var data = new MlbHittingSeasonData(new Key(2025, GameType.R), Instant.EPOCH, 2025,
                players, Map.of(111L, al, 119L, nl), List.of());
        return MlbHittingRankingResult.build(data, MlbHittingSearchCondition.parse(values, 2025, false), Set.of(1L));
    }

    @ParameterizedTest
    @EnumSource(MlbHittingMetric.class)
    void comparesAllMetricsAndKeepsMissingLast(MlbHittingMetric metric) {
        // 昇降順とも同率はID昇順とし、欠損だけ無順位にします。
        var missing = MlbHittingStats.parse(new tools.jackson.databind.json.JsonMapper().readTree("{}"));
        var players = List.of(player(5, stats(1)), player(2, stats(1)), player(3, stats(0)),
                player(4, stats(2)), player(1, missing));
        String sort = "sort=" + metric.key;
        var desc = rank(players, sort).rows();
        var asc = rank(players, sort + "&direction=asc").rows();
        assertEquals(List.of(4L, 2L, 5L, 3L, 1L), desc.stream().map(r -> r.player().playerId()).toList());
        assertEquals(List.of(3L, 2L, 5L, 4L, 1L), asc.stream().map(r -> r.player().playerId()).toList());
        for (var rows : List.of(desc, asc)) {
            assertEquals(Arrays.asList(1, 2, 2, 4, null), rows.stream().map(MlbHittingRankingResult.Row::rank).toList());
        }
    }

    @Test
    void ranksEqualDisplayedAveragesAndPreservesOps() {
        // 表示が同じ率を分数で区別し、打数ゼロでもAPIのOPSを比較します。
        var mapper = new tools.jackson.databind.json.JsonMapper();
        var players = List.of(player(1, MlbHittingStats.parse(mapper.readTree("""
                {"hits":151,"atBats":486,"ops":"1.00"}
                """))), player(2, MlbHittingStats.parse(mapper.readTree("""
                {"hits":181,"atBats":582,"ops":".500"}
                """))), player(3, MlbHittingStats.parse(mapper.readTree("""
                {"hits":0,"atBats":0,"ops":"1.000","caughtStealing":0,"stolenBases":0}
                """))));
        var avg = rank(players, "sort=avg").rows();
        assertEquals(2L, avg.getFirst().player().playerId());
        assertEquals(List.of(".311", ".311", "-"), avg.stream().map(r -> r.cells().get(3)).toList());
        assertEquals(2, avg.get(1).rank());
        assertNull(avg.getLast().rank());
        assertEquals("-", avg.getLast().cells().get(12));
        assertEquals(List.of(1, 1, 3), rank(players, "sort=ops").rows().stream()
                .map(MlbHittingRankingResult.Row::rank).toList());
    }

    @ParameterizedTest
    @ValueSource(ints = {25, 50, 100})
    void keepsTiesAcrossPagesAndClampsHugePages(int size) {
        // 境界の両側で同順位を維持し、上限ページと0件を補正します。
        var players = new ArrayList<MlbHittingRankingItem>();
        for (int i = 1; i <= size + 2; i++) {
            players.add(player(i, stats(i == size + 1 ? 2 : size + 2 - i)));
        }
        var first = rank(players, "size=" + size);
        var last = rank(players, "size=" + size + "&page=" + Long.MAX_VALUE);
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
        String all = "name=山田太&league=AL&division=201&teamId=111&position=DH&minAge=28&maxAge=28"
                + "&batSide=L&country=code:Japan&qualification=custom&minPA=8&minGames=8";
        var found = rank(players, all).rows();
        assertEquals(1, found.size());
        assertEquals(1, found.getFirst().rank());
        assertSame(players.getFirst(), found.getFirst().player());
        assertEquals(8, found.getFirst().player().stats().homeRuns());
        assertEquals(1, rank(players, "name=ｔＥＳＴ1").matched());
        assertEquals(1, rank(players, "qualification=qualified").matched());
        assertEquals(2, rank(players, "qualification=all").matched());
        for (String excluded : List.of("league=NL&teamId=111", "division=203&teamId=111", "position=P",
                "minAge=29", "maxAge=27", "batSide=S", "country=code:USA", "qualification=custom&minPA=11",
                "minGames=11", "name=不存在")) {
            assertEquals(0, rank(players, excluded).matched(), excluded);
        }
    }
}
