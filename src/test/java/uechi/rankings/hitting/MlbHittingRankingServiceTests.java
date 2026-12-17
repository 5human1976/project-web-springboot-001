package uechi.rankings.hitting;

import static org.junit.jupiter.api.Assertions.*;
import static uechi.rankings.hitting.MlbHittingRankingApiServiceTests.*;
import static uechi.rankings.hitting.MlbHittingSeasonData.GameType.*;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;

import org.junit.jupiter.api.Test;

import uechi.MlbApiThrottle;
import uechi.rankings.hitting.MlbHittingRankingCache.State;

/**
 * 【ソースファイル名】
 * MlbHittingRankingServiceTests.java
 *
 * 【概要】
 * 年度合算成績への補完、部分取得と規定打席情報の整合性を検証します。
 *
 * 【作成日】2026-12-17
 * 【最終更新日】2026-12-17
 *
 * @author masa
 * @version 1.0
 */
class MlbHittingRankingServiceTests {
    private static final String TEAMS = """
            {"teams":[{"id":119,"name":"Dodgers","league":{"id":104},"division":{"id":203}},
            {"id":111,"name":"Old","league":{"id":103},"division":{"id":201}}]}
            """;
    private static final String NAMES = """
            {"people":[{"id":1,"firstName":"太郎","lastName":"山田","lastFirstName":"山田 太郎"}]}
            """;
    private final MlbHittingRankingApiServiceTests stub = new MlbHittingRankingApiServiceTests();

    private MlbHittingRankingService service(String... replies) {
        // 現行球団名との照合を固定年度で再現します。
        var clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
        return new MlbHittingRankingService(stub.api(new MlbApiThrottle(), replies), new MlbHittingRankingCache(clock));
    }

    @Test
    void mergesTeamsWithoutAddingTheirStatsAndPreservesZeroPa() {
        // 球団別明細に合算行があっても先頭の年度合算だけを採用します。
        String transfers = """
                {"people":[{"id":1,"stats":[{"group":{"displayName":"hitting"},"splits":[
                {"season":"2025","stat":{"gamesPlayed":7}},
                {"season":"2025","team":{"id":119},"stat":{"gamesPlayed":6,"homeRuns":2}},
                {"season":"2025","team":{"id":111},"stat":{"gamesPlayed":1,"plateAppearances":0}}]}]}]}
                """;
        var svc = service(TEAMS, page(2, row(1, 2), row(2, 1).replace("\"plateAppearances\":15","\"plateAppearances\":0")),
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
        assertEquals(0, second.stats().plateAppearances());
        assertEquals(1, second.stats().stolenBases());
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
}
