package uechi.rankings.pitching;

import static org.junit.jupiter.api.Assertions.*;
import static uechi.rankings.pitching.MlbPitchingRankingApiServiceTests.*;
import static uechi.rankings.pitching.MlbPitchingSeasonData.GameType.*;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;

import org.junit.jupiter.api.Test;

import uechi.MlbApiThrottle;
import uechi.rankings.pitching.MlbPitchingRankingCache.State;

/**
 * 【ソースファイル名】
 * MlbPitchingRankingServiceTests.java
 *
 * 【概要】
 * 年度合算成績への補完、部分取得と規定投球回情報の整合性を検証します。
 *
 * 【作成日】2026-12-18
 * 【最終更新日】2026-12-18
 *
 * @author masa
 * @version 1.0
 */
class MlbPitchingRankingServiceTests {
    private static final String TEAMS = """
            {"teams":[{"id":119,"name":"Dodgers","league":{"id":104},"division":{"id":203}},
            {"id":111,"name":"Old","league":{"id":103},"division":{"id":201}}]}
            """;
    private static final String NAMES = """
            {"people":[{"id":1,"firstName":"太郎","lastName":"山田","lastFirstName":"山田 太郎"}]}
            """;
    private final MlbPitchingRankingApiServiceTests stub = new MlbPitchingRankingApiServiceTests();

    private MlbPitchingRankingService service(String... replies) {
        // 現行球団名との照合を固定年度で再現します。
        var clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
        return new MlbPitchingRankingService(stub.api(new MlbApiThrottle(), replies), new MlbPitchingRankingCache(clock));
    }

    @Test
    void mergesTeamsWithoutAddingTheirStatsAndPreservesZeroWins() {
        // 球団別明細に合算行があっても先頭の年度合算だけを採用します。
        String transfers = """
                {"people":[{"id":1,"stats":[{"group":{"displayName":"pitching"},"splits":[
                {"season":"2025","stat":{"gamesPlayed":7}},
                {"season":"2025","team":{"id":119},"stat":{"gamesPlayed":6,"homeRuns":2}},
                {"season":"2025","team":{"id":111},"stat":{"gamesPlayed":1,"wins":0}}]}]}]}
                """;
        var svc = service(TEAMS, page(2, row(1, 2), row(2, 1).replace("\"wins\":3","\"wins\":0")),
                transfers, NAMES, TEAMS.replace("Old","New"));
        var result = svc.load(2025, R, false, false);
        assertEquals(State.FRESH, result.state());
        assertNull(result.qualifiedIds());
        assertEquals(5, stub.calls.size());
        var first = result.data().items().getFirst();
        assertEquals("山田 太郎", first.japaneseName());
        assertEquals(26, first.age());
        assertEquals(2, first.stats().homeRuns());
        assertEquals(2, first.teams().size());
        assertTrue(first.teams().getFirst().logoAllowed());
        assertFalse(first.teams().getLast().logoAllowed());
        var second = result.data().items().getLast();
        assertNull(second.japaneseName());
        assertEquals(0, second.stats().wins());
        assertEquals(16, second.stats().outs());
        assertEquals("TWP", second.position());
        assertEquals("S", second.throwSide());
        assertThrows(UnsupportedOperationException.class, first.teams()::clear);
    }

    @Test
    void loadsPostseasonQualificationLazilyAndInvalidatesOnRefresh() {
        // 規定情報を初回選択時だけ取得し、成績更新後は再判定します。
        String stats = page(1, row(1, 1));
        var svc = service(TEAMS, stats, NAMES, TEAMS, stats, TEAMS, stats, NAMES, TEAMS, page(0));
        assertNull(svc.load(2025, P, false, false).qualifiedIds());
        assertEquals(4, stub.calls.size());
        assertEquals(Set.of(1L), svc.load(2025, P, false, true).qualifiedIds());
        assertEquals(Set.of(1L), svc.load(2025, P, false, true).qualifiedIds());
        assertEquals(5, stub.calls.size());
        assertTrue(stub.calls.get(4).uri().getQuery().contains("gameType=P&playerPool=Qualified"));
        assertNull(svc.load(2025, P, true, false).qualifiedIds());
        assertEquals(Set.of(), svc.load(2025, P, false, true).qualifiedIds());
    }

    @Test
    void rejectsMismatchedQualifiedStatsWithoutLosingAll() {
        // 更新時点の違う規定情報を拒否し、全選手の成績を残します。
        var svc = service(TEAMS, page(1, row(1, 1)), NAMES, TEAMS,
                page(1, row(1, 1).replace("\"homeRuns\":2", "\"homeRuns\":3")));
        var result = svc.load(2025, R, false, true);
        assertNull(result.qualifiedIds());
        assertNotNull(result.notice());
        assertSame(result.data(), svc.load(2025, R, false, false).data());
        assertNull(svc.load(2025, R, false, true).qualifiedIds());
        assertEquals(5, stub.calls.size());
    }

    @Test
    void distinguishesMissingSupplementsEmptyAndFailure() {
        // 補助データの不足、正常な空配列、必須データの破損を区別します。
        var svc = service(TEAMS, page(1, row(1, 2)), "{}", "{}", TEAMS, TEAMS, page(0), TEAMS, "{}");
        var partial = svc.load(2025, R, false, false);
        assertEquals(State.PARTIAL, partial.state());
        assertFalse(partial.data().items().getFirst().membershipsComplete());
        assertFalse(partial.data().warnings().isEmpty());
        assertTrue(svc.load(2025, P, false, false).data().items().isEmpty());
        assertEquals(State.UNAVAILABLE, svc.load(2024, R, false, false).state());
    }

    @Test
    void reportsConflictsAndRecoversMissingOuts() {
        // 同じ取得内で矛盾と片側欠損を区別し、勝利数を維持します。
        var svc = service(TEAMS, page(2, row(1, 1).replace("\"outs\":16", "\"outs\":15"),
                row(2, 1).replace("\"outs\":16", "\"outs\":null")), NAMES, TEAMS);
        var result = svc.load(2025, R, false, false);
        assertEquals(State.PARTIAL, result.state());
        assertTrue(result.data().warnings().stream().anyMatch(w -> w.contains("一致しない")));
        assertTrue(result.data().warnings().stream().anyMatch(w -> w.contains("補完")));
        var first = result.data().items().getFirst().stats();
        assertNull(first.outs());
        assertEquals(3, first.wins());
        assertEquals(16, result.data().items().getLast().stats().outs());
    }

    @Test
    void batchesTransfersAt120() {
        // 121人の補助情報を120人と1人に分割し、空応答でも年度合算を残します。
        var rows = java.util.stream.IntStream.rangeClosed(1, 121).mapToObj(i -> row(i, 2)).toArray(String[]::new);
        var svc = service(TEAMS, page(121, rows), "{\"people\":[]}", "{\"people\":[]}", NAMES, TEAMS);
        assertEquals(121, svc.load(2025, R, false, false).data().items().size());
        assertEquals(120, stub.calls.get(2).uri().getQuery().split("&")[0].split(",").length);
        assertTrue(stub.calls.get(3).uri().getQuery().startsWith("personIds=121&hydrate=stats(group=[pitching]"));
    }
}
