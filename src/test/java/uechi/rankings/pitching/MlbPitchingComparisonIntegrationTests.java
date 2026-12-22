package uechi.rankings.pitching;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static uechi.rankings.pitching.MlbPitchingRankingApiServiceTests.*;
import static uechi.rankings.pitching.MlbPitchingSeasonData.GameType.R;

import java.io.ByteArrayOutputStream;
import java.time.*;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.Test;
import uechi.MlbApiThrottle;
import uechi.rankings.pitching.MlbPitchingRankingApiService.Deadline;
import uechi.rankings.pitching.MlbPitchingSeasonData.FetchIssue;

/**
 * 【ソースファイル名】
 * MlbPitchingComparisonIntegrationTests.java
 *
 * 【概要】
 * 年度取得と履歴通信で共有する制限と補完失敗時の成績品質を検証します。
 *
 * 【作成日】2026-12-22
 * 【最終更新日】2026-12-22
 *
 * @author masa
 * @version 1.0
 */
class MlbPitchingComparisonIntegrationTests {
    private static final String TEAMS = """
            {"teams":[{"id":119,"name":"Dodgers","league":{"id":104},"division":{"id":203}}]}
            """;
    private final MlbPitchingRankingApiServiceTests stub = new MlbPitchingRankingApiServiceTests();
    private final Clock clock = Clock.fixed(Instant.parse("2026-08-01T00:00:00Z"), ZoneOffset.UTC);

    @Test
    void profileFailureDoesNotInvalidatePopulation() {
        // 日本語名だけ取得できなくても検証済みAllを維持し、規定到達者を再取得しないことを確認します。
        var api = stub.api(new MlbApiThrottle(), TEAMS, page(1,row(1,1)), "{}", TEAMS);
        var rankings = new MlbPitchingRankingService(api,new MlbPitchingRankingCache(clock));
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(7);
        var result = rankings.loadForComparison(2025,R,end);
        assertEquals(MlbPitchingRankingCache.State.PARTIAL,result.state());
        assertTrue(result.data().populationVerified());
        assertEquals(java.util.Set.of(FetchIssue.PROFILE),result.data().issues());
        assertEquals(result.data().issues(),result.data().withoutLogos().issues());
        assertNull(result.data().items().getFirst().japaneseName());
        assertEquals("Test",result.data().items().getFirst().fullName());
        assertSame(result.data(),rankings.loadForComparison(2025,R,end).data());
        assertEquals(4,stub.calls.size());
        assertTrue(stub.calls.stream().allMatch(r -> r.timeout().orElseThrow().compareTo(Duration.ofSeconds(7)) <= 0));
        assertTrue(stub.calls.stream().noneMatch(r -> r.uri().toString().contains("Qualified")));
    }

    @Test
    void throttleInBothDirections() {
        // 履歴側の429で年度側を止め、解除後は年度側の429で履歴を止めます。
        Clock time = mock(Clock.class);
        when(time.instant()).thenReturn(Instant.EPOCH);
        var throttle = new MlbApiThrottle(time);
        var api = stub.api(throttle,"429","429");
        var rankings = new MlbPitchingRankingService(api,new MlbPitchingRankingCache(clock));
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(120);
        assertThrows(IllegalStateException.class,()->rankings.loadForComparison(2025,R,System.nanoTime()-1));
        assertThrows(IllegalStateException.class,()->api.pitchingHistory(1,R,System.nanoTime()-1));
        assertTrue(stub.calls.isEmpty());
        assertThrows(IllegalStateException.class,()->api.pitchingHistory(1,R,end));
        assertTrue(stub.calls.getFirst().uri().toString().contains("stats=yearByYear&group=pitching&sportId=1&gameType=R"));
        assertTrue(stub.calls.getFirst().timeout().orElseThrow().compareTo(Duration.ofSeconds(30)) <= 0);
        when(time.instant()).thenReturn(Instant.EPOCH.plusSeconds(1));
        assertNull(rankings.loadForComparison(2025,R,end).data());
        assertEquals(1,stub.calls.size());
        when(time.instant()).thenReturn(Instant.EPOCH.plusSeconds(2));
        assertFalse(throttle.limited());
        assertNull(rankings.loadForComparison(2024,R,end).data());
        assertTrue(throttle.limited());
        assertThrows(IllegalStateException.class,()->api.pitchingHistory(2,R,end));
        assertEquals(2,stub.calls.size());
    }

    @Test
    void bodyBoundaries() throws Exception {
        // 空白を含む有効なJSONを使用して受信・展開上限を独立に検証します。
        for (boolean gzip : List.of(false,true)) {
            int limit = (gzip ? 16 : 8) * 1024 * 1024;
            var encoding = gzip ? List.of("gzip") : List.<String>of();
            for (int size : List.of(limit-1,limit,limit+1)) {
                byte[] body = new byte[size];
                java.util.Arrays.fill(body,(byte)' ');
                body[0]='{';
                body[1]='}';
                if (gzip) {
                    var buffer = new ByteArrayOutputStream();
                    try (var zip = new GZIPOutputStream(buffer)) {
                        zip.write(body);
                    }
                    body = buffer.toByteArray();
                }
                byte[] input = body;
                var deadline = Deadline.after(Duration.ofSeconds(10));
                if (size <= limit) {
                    assertEquals(size,MlbPitchingRankingApiService.decode(input,encoding,deadline).length);
                } else {
                    assertThrows(IllegalStateException.class,()->MlbPitchingRankingApiService.decode(input,encoding,deadline));
                }
            }
        }
        assertThrows(IllegalStateException.class,()->MlbPitchingRankingApiService.decode(
                new byte[]{1,2},List.of("gzip"),Deadline.after(Duration.ofSeconds(1))));
    }
}
