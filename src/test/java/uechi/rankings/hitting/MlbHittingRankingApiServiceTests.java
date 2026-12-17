package uechi.rankings.hitting;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;
import uechi.MlbApiThrottle;
import uechi.players.MlbPlayerListApiService;
import uechi.players.MlbPlayerListCache;
import uechi.players.MlbPlayerListService;
import uechi.rankings.hitting.MlbHittingRankingApiService.Deadline;
import uechi.rankings.hitting.MlbHittingSeasonData.GameType;
import uechi.rankings.hitting.MlbHittingSeasonData.Key;

/**
 * 【ソースファイル名】
 * MlbHittingRankingApiServiceTests.java
 *
 * 【概要】
 * 実通信を置換し、打撃成績の型、ページ整合性、制限時の送信停止を検証します。
 *
 * 【作成日】2026-12-17
 * 【最終更新日】2026-12-17
 *
 * @author masa
 * @version 1.0
 */
class MlbHittingRankingApiServiceTests {
    static final String STAT = """
            {"gamesPlayed":7,"plateAppearances":15,"atBats":10,"avg":".400","hits":4,"doubles":1,
            "triples":0,"homeRuns":2,"rbi":5,"runs":3,"stolenBases":1,"caughtStealing":1,
            "stolenBasePercentage":".500","baseOnBalls":2,"intentionalWalks":1,"strikeOuts":3,
            "hitByPitch":1,"obp":".500","slg":"1.100","ops":"1.600","totalBases":11,
            "groundIntoDoublePlay":0,"sacFlies":1,"sacBunts":1}
            """;
    static final Key KEY = new Key(2025, GameType.R);
    final JsonMapper mapper = new JsonMapper();
    final HttpClient client = mock(HttpClient.class);
    final List<HttpRequest> calls = new ArrayList<>();

    static String row(int id, int teams) {
        // 年度合算行には球団が一つしかない移籍選手の応答も再現します。
        return """
                {"season":"2025","player":{"id":%d,"fullName":"Test","primaryPosition":{"abbreviation":"DH"},
                "birthCountry":"Japan","birthDate":"1999-12-31","batSide":{"code":"L"}},
                "team":{"id":119},"numTeams":%d,"stat":%s}
                """.formatted(id, teams, STAT);
    }

    static String page(int total, String... rows) {
        // 同順位補助行が通常行に混ざらないことも確認します。
        return """
                {"stats":[{"group":{"displayName":"hitting"},"totalSplits":%d,"splits":[%s],
                "splitsTiedWithLimit":[{}]}]}
                """.formatted(total, String.join(",", rows));
    }

    @SuppressWarnings("unchecked")
    MlbHittingRankingApiService api(MlbApiThrottle throttle, String... responses) {
        // URLと送信回数を記録し、指定順に本文または429を返します。
        doAnswer(invocation -> {
            calls.add(invocation.getArgument(0));
            String body = responses[calls.size() - 1];
            HttpResponse<byte[]> response = mock(HttpResponse.class);
            when(response.statusCode()).thenReturn(body.equals("429") ? 429 : 200);
            when(response.headers()).thenReturn(HttpHeaders.of(Map.of("Retry-After", List.of("2")), (k,v) -> true));
            when(response.body()).thenReturn(body.getBytes(StandardCharsets.UTF_8));
            return CompletableFuture.completedFuture(response);
        }).when(client).sendAsync(any(), any());
        return new MlbHittingRankingApiService(client, mapper, throttle);
    }

    @Test
    void parsesAllMetricsAndRejectsInvalidValues() {
        // 24項目を個別の期待値と照合し、文字列の率の桁数も保持します。
        assertEquals(24, MlbHittingMetric.values().length);
        assertEquals(new MlbHittingStats(7, 15, 10, new BigDecimal(".400"), 4, 1, 0, 2, 5, 3, 1, 1,
                new BigDecimal(".500"), 2, 1, 3, 1, new BigDecimal(".500"), new BigDecimal("1.100"),
                new BigDecimal("1.600"), 11, 0, 1, 1), MlbHittingStats.parse(mapper.readTree(STAT)));
        var invalid = MlbHittingStats.parse(mapper.readTree("""
                {"hits":0,"homeRuns":"2","runs":-1,"atBats":null,"doubles":2147483648,"triples":1.5,
                "avg":0.4,"ops":"NaN","stolenBasePercentage":".---"}
                """));
        assertEquals(0, invalid.hits());
        assertNull(invalid.homeRuns());
        assertNull(invalid.runs());
        assertNull(invalid.plateAppearances());
        assertNull(invalid.atBats());
        assertNull(invalid.doubles());
        assertNull(invalid.triples());
        assertNull(invalid.avg());
        assertNull(invalid.ops());
        assertNull(invalid.stolenBasePercentage());
    }

    @Test
    void keepsProvidedOpsAndStealsIndependentlyOfAtBats() {
        // 打数ゼロでも有効なOPSと盗塁を残し、打率だけを算出不能とします。
        var zero = MlbHittingStats.parse(mapper.readTree("""
                {"atBats":0,"hits":0,"avg":".000","ops":"1.000","stolenBases":1,"caughtStealing":0}
                """));
        assertFalse(MlbHittingMetric.AVG.available(zero));
        assertTrue(MlbHittingMetric.OPS.available(zero));
        assertEquals(new BigDecimal("1.000"), zero.ops());
        assertTrue(MlbHittingMetric.SB_PERCENT.available(zero));
        assertFalse(MlbHittingMetric.OBP.available(zero));
    }

    @Test
    void comparesBeforeRoundingAndWidensBeforeAddition() {
        // 同じ表示打率と、積がlongに収まらない出塁率を比較します。
        var left = MlbHittingStats.parse(mapper.readTree("""
                {"hits":181,"atBats":582,"baseOnBalls":2147483647,"hitByPitch":2147483647,"sacFlies":0}
                """));
        var right = MlbHittingStats.parse(mapper.readTree("""
                {"hits":151,"atBats":486,"baseOnBalls":2147483647,"hitByPitch":2147483647,"sacFlies":0}
                """));
        assertTrue(MlbHittingMetric.AVG.compareValid(left, right) > 0);
        assertTrue(MlbHittingMetric.OBP.compareValid(left, right) < 0);
    }

    @Test
    void pagesByReceivedCountAndLimitsTimeout() {
        // 受信行数だけoffsetを進め、短い残り時間を通信に適用します。
        var source = api(new MlbApiThrottle(), page(2, row(1, 1)), page(2, row(2, 1)));
        assertEquals(2, source.stats(KEY, false, Deadline.after(Duration.ofSeconds(8))).size());
        assertTrue(calls.get(0).uri().getQuery().contains("gameType=R&playerPool=All&hydrate=person"));
        assertTrue(calls.get(1).uri().getQuery().endsWith("offset=1"));
        assertTrue(calls.get(1).timeout().orElseThrow().compareTo(Duration.ofSeconds(8)) <= 0);
    }

    @Test
    void rejectsMalformedAndInconsistentPages() {
        // 正常ゼロ、途中空、重複、総数変更、年度違い、区分違いを区別します。
        String first = page(2, row(1, 1));
        var source = api(new MlbApiThrottle(), page(0), first, page(2), first, first, first, page(3, row(2, 1)),
                first.replace("2025", "2024"), first.replace("\"season\"", "\"gameType\":\"P\",\"season\""), "{");
        assertTrue(source.stats(KEY, false, Deadline.after(Duration.ofSeconds(120))).isEmpty());
        assertEquals(Duration.ofSeconds(30), calls.getFirst().timeout().orElseThrow());
        for (int i = 0; i < 6; i++) {
            assertThrows(RuntimeException.class, () -> source.stats(KEY, false, Deadline.after(Duration.ofSeconds(5))));
        }
        assertEquals(10, calls.size());
    }

    @Test
    void cancelsUnfinishedBody() {
        // 本文未着時に待機を打ち切り、通信の取消を要求します。
        var pending = new CompletableFuture<HttpResponse<byte[]>>();
        doReturn(pending).when(client).sendAsync(any(), any());
        var source = new MlbHittingRankingApiService(client, mapper, new MlbApiThrottle());
        assertThrows(IllegalStateException.class, () -> source.stats(KEY, false, Deadline.after(Duration.ofMillis(150))));
        assertTrue(pending.isCancelled());
    }

    @Test
    @SuppressWarnings("unchecked")
    void playerListThrottleAlsoBlocksRanking() throws Exception {
        // 選手一覧で受信した429の抑止中はランキング側も送信しないことを確認します。
        var gate = new MlbApiThrottle();
        HttpResponse<String> denied = mock(HttpResponse.class);
        when(denied.statusCode()).thenReturn(429);
        when(denied.headers()).thenReturn(HttpHeaders.of(Map.of(), (k,v) -> true));
        doReturn(denied).when(client).send(any(), any());
        var players = new MlbPlayerListService(new MlbPlayerListApiService(client, mapper, gate), new MlbPlayerListCache());
        players.getSeason(2025);
        assertTrue(gate.limited());
        var source = api(gate, page(0));
        assertThrows(IllegalStateException.class, () -> source.stats(KEY, false, Deadline.after(Duration.ofSeconds(5))));
        assertTrue(calls.isEmpty());
    }

    @Test
    void sharesThrottleWithPlayerListAndResumes() throws Exception {
        // ランキングへの429で選手一覧も抑止し、期限後に要求を再開します。
        var clock = mock(Clock.class);
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        when(clock.instant()).thenReturn(now);
        var gate = new MlbApiThrottle(clock);
        var source = api(gate, "429", page(0));
        var players = new MlbPlayerListService(new MlbPlayerListApiService(client, mapper, gate), new MlbPlayerListCache());
        var deadline = Deadline.after(Duration.ofSeconds(10));
        assertThrows(IllegalStateException.class, () -> source.stats(KEY, false, deadline));
        players.getSeason(2025);
        verify(client, never()).send(any(), any());
        assertThrows(IllegalStateException.class, () -> source.stats(KEY, false, deadline));
        when(clock.instant()).thenReturn(now.plusSeconds(2));
        assertTrue(source.stats(KEY, false, deadline).isEmpty());
        assertEquals(2, calls.size());
        gate.recordLimit("invalid");
        when(clock.instant()).thenReturn(now.plusSeconds(61));
        assertTrue(gate.limited());
        when(clock.instant()).thenReturn(now.plusSeconds(62));
        assertFalse(gate.limited());
    }
}
