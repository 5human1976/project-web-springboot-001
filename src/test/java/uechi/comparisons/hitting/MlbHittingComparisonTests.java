package uechi.comparisons.hitting;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static uechi.rankings.hitting.MlbHittingSeasonData.GameType.R;
import static uechi.comparisons.hitting.MlbHittingRadarMetric.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import uechi.rankings.hitting.*;
import uechi.rankings.hitting.MlbHittingRankingCache.*;
import uechi.comparisons.hitting.MlbHittingHistoryService.*;

/**
 * 【ソースファイル名】
 * MlbHittingComparisonTests.java
 *
 * 【概要】
 * 年度比較の取得単位、相対評価、履歴の境界条件を検証します。
 *
 * 【作成日】2026-12-21
 * 【最終更新日】2026-12-22
 *
 * @author masa
 * @version 1.0
 */
class MlbHittingComparisonTests {
    private final JsonMapper json = JsonMapper.builder().build();
    private final MlbHittingHistoryService parser = new MlbHittingHistoryService(null, json, null);
    private final MlbHittingRadarService radar = new MlbHittingRadarService();

    private MlbHittingStats stats(int hr) {
        // 分母を固定し、同値と評価方向を検証します。
        return MlbHittingStats.parse(json.createObjectNode().put("plateAppearances", 10)
                .put("homeRuns", hr).put("strikeOuts", hr).put("stolenBases", 0).put("atBats", 0).put("ops", "1.000"));
    }

    @Test
    void candidatesOnly() {
        // 選択前に同年の取得や規定照合を重複させないことを確認します。
        var rankings = mock(MlbHittingRankingService.class);
        var history = mock(MlbHittingHistoryService.class);
        when(rankings.loadForComparison(eq(2024), eq(R), eq(false), anyLong())).thenReturn(season(2024, 1, 2));
        var service = new MlbHittingComparisonService(rankings, history, new MlbHittingHistoryCache(), radar);
        assertEquals(1, service.candidates(2024, 2024, R).size());
        verify(rankings).loadForComparison(eq(2024), eq(R), eq(false), anyLong());
        verifyNoMoreInteractions(rankings, history);
    }

    @Test
    void compressionAndDeadline() throws Exception {
        // 圧縮と非圧縮の本文、破損、受信上限、期限切れを確認します。
        var bytes = new java.io.ByteArrayOutputStream();
        byte[] plain = {1, 2, 3};
        try (var gzip = new java.util.zip.GZIPOutputStream(bytes)) {
            gzip.write(plain);
        }
        var deadline = Deadline.after(Duration.ofSeconds(5));
        assertArrayEquals(plain, MlbHittingHistoryService.decode(bytes.toByteArray(), List.of("gzip"), deadline));
        assertArrayEquals(plain, MlbHittingHistoryService.decode(plain, List.of(), deadline));
        assertThrows(IllegalStateException.class, () -> MlbHittingHistoryService.decode(plain, List.of("gzip"), deadline));
        assertThrows(IllegalStateException.class, () -> MlbHittingHistoryService.decode(
                new byte[MlbHittingHistoryService.WIRE_LIMIT + 1], List.of(), deadline));
        assertThrows(IllegalStateException.class, () -> MlbHittingHistoryService.decode(plain, List.of(),
                new Deadline(System.nanoTime() - 1)));
    }

    @Test
    void simultaneousRequests() throws Exception {
        // 先行する取得の完了を待つ間に同じキーで再通信しないことを確認します。
        var cache = new MlbHittingHistoryCache();
        var key = new MlbHittingHistoryCache.Key(1, R);
        var deadline = Deadline.after(Duration.ofSeconds(10));
        var started = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CompletableFuture<History>();
        try (var workers = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var owner = workers.submit(() -> cache.load(key, deadline, () -> {
                started.countDown();
                return release.orTimeout(5, java.util.concurrent.TimeUnit.SECONDS).join();
            }));
            assertTrue(started.await(3, java.util.concurrent.TimeUnit.SECONDS));
            var waiting = cache.load(key, Deadline.after(Duration.ofMillis(100)), () -> fail());
            assertNull(waiting.fetchedAt());
            var good = new History(Map.of(), Instant.EPOCH, List.of());
            release.complete(good);
            assertSame(good, owner.get());
            assertSame(good, cache.load(key, deadline, () -> fail()));
        }
    }

    @Test
    void midpointAndZero() {
        // 同値、逆評価、分母ゼロ、正常ゼロを同じ基準集団で確認します。
        var pool = List.of(stats(1), stats(2), stats(2), stats(4));
        var result = radar.evaluate(stats(1), pool);
        assertEquals("12.5", result.get(HR).percentile().toString());
        assertEquals("87.5", result.get(SO).percentile().toString());
        assertEquals("50.0", result.get(SB).percentile().toString());
        assertEquals("50.0", radar.evaluate(stats(2), pool).get(HR).percentile().toString());
        assertFalse(result.containsKey(AVG));
        assertEquals("-", MlbHittingMetric.AVG.format(stats(1)));
        assertEquals("1.000", MlbHittingMetric.OPS.format(stats(1)));
        assertEquals("0", MlbHittingMetric.SB.format(stats(1)));
        assertTrue(radar.evaluate(stats(1), List.of()).isEmpty());
    }

    private Result season(int year, int hr, int other) {
        // 年度ごとに異なる基準集団を作成します。
        var items = List.of(item(1, hr), item(2, other));
        return new Result(State.FRESH, new MlbHittingSeasonData(new MlbHittingSeasonData.Key(year, R),
                Instant.EPOCH, 2026, items, Map.of(), List.of()), Set.of(2L), null);
    }

    private MlbHittingRankingItem item(long id, int hr) {
        // 同名選手をIDで識別します。
        return new MlbHittingRankingItem(id, "Test", null, 30, "TWP", "L", null, List.of(), true, stats(hr));
    }

    @Test
    void samePlayerDifferentYears() {
        // 同じ選手の履歴を共有し、対象年ごとに異なる百分位を確認します。
        var rankings = mock(MlbHittingRankingService.class);
        var history = mock(MlbHittingHistoryService.class);
        when(rankings.loadForComparison(eq(2022), eq(R), eq(true), anyLong())).thenReturn(season(2022, 1, 2));
        when(rankings.loadForComparison(eq(2024), eq(R), eq(true), anyLong())).thenReturn(season(2024, 4, 3));
        when(history.fetch(eq(1L), eq(R), any())).thenReturn(new History(Map.of(), Instant.EPOCH, List.of()));
        var service = new MlbHittingComparisonService(rankings, history, new MlbHittingHistoryCache(), radar);
        var result = service.compare(new MlbHittingComparisonCondition(2022, 2024, R, 1, 1));
        // 両年度と履歴が同じ単調時計の期限を受け取ることを確認します。
        var end = org.mockito.ArgumentCaptor.forClass(Long.class);
        verify(rankings, times(2)).loadForComparison(anyInt(), eq(R), eq(true), end.capture());
        assertEquals(end.getAllValues().getFirst(), end.getValue());
        verify(history).fetch(eq(1L), eq(R), argThat(deadline -> deadline.end() == end.getValue()));
        assertEquals(1, result.histories().size());
        assertEquals(24, result.rows().size());
        assertEquals(List.of(1, 4), result.bars(MlbHittingComparisonMetric.HR));
        assertEquals(Arrays.asList(1, null, 4), result.series(1, MlbHittingComparisonMetric.HR));
        assertEquals("0.0", result.a().scores().get(HR).percentile().toString());
        assertEquals("100.0", result.b().scores().get(HR).percentile().toString());
        assertTrue(result.radarVisible());
        assertFalse(result.a().qualified());
        verify(history).fetch(eq(1L), eq(R), any());
        assertThrows(IllegalArgumentException.class, () -> new MlbHittingComparisonCondition(2024, 2024, R, 1, 1));
    }

    @Test
    void sharedSeasonAndFailedQualification() {
        // 判定失敗時にも両選手の年度合算値を保持します。
        var rankings = mock(MlbHittingRankingService.class);
        when(rankings.loadForComparison(eq(2024), eq(R), eq(true), anyLong())).thenReturn(new Result(State.FRESH,
                season(2024, 1, 2).data(), null, null));
        var history = mock(MlbHittingHistoryService.class);
        when(history.fetch(anyLong(), eq(R), any())).thenReturn(new History(Map.of(), Instant.EPOCH, List.of()));
        var service = new MlbHittingComparisonService(rankings, history,
                new MlbHittingHistoryCache(), radar);
        var result = service.compare(new MlbHittingComparisonCondition(2024, 2024, R, 1, 2));
        assertFalse(result.radarVisible());
        assertNull(result.a().qualified());
        assertEquals(List.of(1, 2), result.bars(MlbHittingComparisonMetric.HR));
        verify(rankings).loadForComparison(eq(2024), eq(R), eq(true), anyLong());
    }

    @Test
    void transfer() {
        // 球団行と合算行を同時に与え、二重加算を防止します。
        var root = json.readTree("""
                {"stats":[{"group":{"displayName":"hitting"},"type":{"displayName":"yearByYear"},"splits":[]}]}
                """);
        var rows = (tools.jackson.databind.node.ArrayNode) root.path("stats").path(0).path("splits");
        for (int i = 0; i < 3; i++) {
            var row = rows.addObject().put("season", "2025").put("gameType", "R");
            row.putObject("player").put("id", 1);
            row.putObject("sport").put("id", 1);
            row.putObject("stat").put("homeRuns", i == 0 ? 10 : 5);
            if (i == 0) {
                row.put("numTeams", 2);
            } else {
                row.putObject("team").put("id", i);
            }
        }
        assertEquals(10, parser.parse(root, 1, R, 2025).years().get(2025).homeRuns());
        assertThrows(IllegalStateException.class, () -> parser.parse(root, 2, R, 2025));
        rows.remove(0);
        assertTrue(parser.parse(root, 1, R, 2025).years().isEmpty());
    }

    @Test
    void cacheExpiryAndEviction() {
        // 30分境界と障害後の再取得抑止、65件目の追放を検証します。
        var clock = mock(Clock.class);
        when(clock.instant()).thenReturn(Instant.EPOCH);
        var cache = new MlbHittingHistoryCache(clock);
        var key = new MlbHittingHistoryCache.Key(1, R);
        var deadline = Deadline.after(Duration.ofSeconds(10));
        var good = new History(Map.of(2024, stats(3)), Instant.EPOCH, List.of());
        cache.load(key, deadline, () -> good);
        when(clock.instant()).thenReturn(Instant.EPOCH.plusSeconds(1799));
        assertSame(good, cache.load(key, deadline, () -> fail()));
        when(clock.instant()).thenReturn(Instant.EPOCH.plusSeconds(1800));
        assertEquals(good.years(), cache.load(key, deadline, () -> { throw new IllegalStateException(); }).years());
        assertFalse(cache.load(key, deadline, () -> fail()).warnings().isEmpty());
        for (int i = 2; i <= 65; i++) {
            cache.load(new MlbHittingHistoryCache.Key(i, R), deadline, () -> good);
        }
        assertSame(good, cache.load(key, deadline, () -> good));
        assertThrows(IllegalStateException.class, () -> cache.load(key, new Deadline(System.nanoTime() - 1), () -> good));
    }
}
