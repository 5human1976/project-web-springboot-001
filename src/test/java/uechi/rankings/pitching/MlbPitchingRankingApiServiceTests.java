package uechi.rankings.pitching;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.util.concurrent.Flow;
import java.util.zip.GZIPOutputStream;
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
import uechi.rankings.pitching.MlbPitchingRankingApiService.Deadline;
import uechi.rankings.pitching.MlbPitchingSeasonData.GameType;
import uechi.rankings.pitching.MlbPitchingSeasonData.Key;

/**
 * 【ソースファイル名】
 * MlbPitchingRankingApiServiceTests.java
 *
 * 【概要】
 * 実通信を置換し、投手成績の型、ページ整合性、制限時の送信停止を検証します。
 *
 * 【作成日】2026-12-18
 * 【最終更新日】2026-12-18
 *
 * @author masa
 * @version 1.0
 */
class MlbPitchingRankingApiServiceTests {
    static final String STAT = """
            {"gamesPlayed":7,"gamesStarted":2,"gamesFinished":1,"wins":3,"losses":1,"winPercentage":".750",
            "inningsPitched":"5.1","outs":16,"era":"3.38","whip":"1.50","strikeOuts":8,"strikeoutsPer9Inn":"13.50",
            "baseOnBalls":2,"intentionalWalks":1,"walksPer9Inn":"3.38","hits":6,"homeRuns":2,"hitsPer9Inn":"10.13",
            "runs":3,"earnedRuns":2,"saves":1,"holds":0,"blownSaves":1,"completeGames":0,"shutouts":0,
            "hitByPitch":1,"strikeoutWalkRatio":"4.00","battersFaced":25,"numberOfPitches":96}
            """;
    static final Key KEY = new Key(2025, GameType.R);
    final JsonMapper mapper = new JsonMapper();
    final HttpClient client = mock(HttpClient.class);
    final List<HttpRequest> calls = new ArrayList<>();

    static String row(int id, int teams) {
        // 年度合算行には球団が一つしかない移籍選手の応答も再現します。
        return """
                {"season":"2025","player":{"id":%d,"fullName":"Test","primaryPosition":{"abbreviation":"TWP"},
                "birthCountry":"Japan","birthDate":"1999-12-31","batSide":{"code":"L"},"pitchHand":{"code":"S"}},
                "team":{"id":119},"numTeams":%d,"stat":%s}
                """.formatted(id, teams, STAT);
    }

    static String page(int total, String... rows) {
        // 同順位補助行が通常行に混ざらないことも確認します。
        return """
                {"stats":[{"group":{"displayName":"pitching"},"totalSplits":%d,"splits":[%s],
                "splitsTiedWithLimit":[{}]}]}
                """.formatted(total, String.join(",", rows));
    }

    @SuppressWarnings("unchecked")
    MlbPitchingRankingApiService api(MlbApiThrottle throttle, String... responses) {
        // URLと送信回数を記録し、指定順に本文または429を返します。
        doAnswer(invocation -> {
            calls.add(invocation.getArgument(0));
            String body = responses[calls.size() - 1];
            HttpResponse<byte[]> response = mock(HttpResponse.class);
            when(response.statusCode()).thenReturn(body.equals("429") ? 429 : 200);
            when(response.headers()).thenReturn(HttpHeaders.of(Map.of("Retry-After", List.of("2")), (k,v) -> true));
            // 本番の受信処理にヘッダーと本文を渡し、429の即時共有も検査します。
            HttpResponse.BodyHandler<byte[]> handler = invocation.getArgument(1);
            var info = mock(HttpResponse.ResponseInfo.class);
            int status = response.statusCode();
            var headers = response.headers();
            when(info.statusCode()).thenReturn(status);
            when(info.headers()).thenReturn(headers);
            var subscriber = handler.apply(info);
            subscriber.onSubscribe(mock(Flow.Subscription.class));
            subscriber.onNext(List.of(ByteBuffer.wrap(body.getBytes(StandardCharsets.UTF_8))));
            subscriber.onComplete();
            byte[] received = subscriber.getBody().toCompletableFuture().join();
            when(response.body()).thenReturn(received);
            return CompletableFuture.completedFuture(response);
        }).when(client).sendAsync(any(), any());
        return new MlbPitchingRankingApiService(client, mapper, throttle);
    }

    private MlbPitchingStats parse(String json) {
        // 取得した成績本体と同じ形式で検証します。
        return MlbPitchingStats.parse(mapper.readTree(json));
    }

    @Test
    void parsesAllMetricsAndRejectsInvalidValues() {
        // 表示28項目の対応と、独立した内部アウト数を確認します。
        var stats = parse(STAT);
        assertEquals(28, MlbPitchingMetric.values().length);
        assertEquals(16, stats.outs());
        assertFalse(stats.incomplete());
        assertEquals(new BigDecimal("3.38"), stats.era());
        assertEquals(List.of("7","2","1","3","1","0.750","5.1","3.38","1.50","8","13.50","2","1",
                "3.38","6","2","10.13","3","2","1","0","1","0","0","1","4.00","25","96"),
                java.util.Arrays.stream(MlbPitchingMetric.values()).map(m -> m.format(stats)).toList());
        var invalid = parse("""
                {"wins":0,"gamesPlayed":-1,"hits":null,"losses":"2","strikeOuts":1.2,"saves":2147483648}
                """);
        assertEquals(0, invalid.wins());
        assertNull(invalid.losses());
        assertNull(invalid.hits());
        assertNull(invalid.gamesPlayed());
        assertNull(invalid.strikeOuts());
        assertNull(invalid.saves());
        assertNull(invalid.era());
    }

    @Test
    void verifiesInningsAndRecoversFromEitherField() {
        // IPの端数はアウト数で処理し、上限を超える入力と不正な表記を拒否します。
        for (int i : new int[]{0, 1, 2, 15, 16, 17, Integer.MAX_VALUE}) {
            String ip = i / 3 + "." + i % 3;
            assertEquals(i, MlbPitchingStats.parseOuts(ip));
            assertEquals(ip, parse("{\"outs\":" + i + "}").formatIP());
        }
        for (String bad : List.of("5.3","5.9","-1.0","5.10","5","715827882.2","999999999999.0","")) {
            assertNull(MlbPitchingStats.parseOuts(bad));
        }
        assertEquals(17, parse("{\"inningsPitched\":\"5.2\",\"outs\":-1}").outs());
        assertEquals(16, parse("{\"inningsPitched\":\"5.9\",\"outs\":16}").outs());
        assertEquals(16, parse("{\"inningsPitched\":\"5.1\"}").outs());
        assertNull(parse("{\"outs\":2147483648}").outs());
    }

    @Test
    void separatesConflictsZeroAndMissingDenominators() {
        // 矛盾や0アウトではOUTを使う率だけを無効とし、他の率を残します。
        for (var stats : List.of(parse(STAT.replace("\"outs\":16", "\"outs\":17")),
                parse(STAT.replace("5.1","0.0").replace("\"outs\":16", "\"outs\":0")))) {
            for (String key : List.of("era","whip","strikeoutsPer9Inn","walksPer9Inn","hitsPer9Inn")) {
                assertFalse(MlbPitchingMetric.fromKey(key).available(stats));
            }
            assertTrue(MlbPitchingMetric.K_BB.available(stats));
            assertTrue(MlbPitchingMetric.W_PERCENT.available(stats));
        }
        var zero = parse("""
                {"outs":1,"earnedRuns":0,"baseOnBalls":0,"wins":0,"losses":0,"strikeOuts":2}
                """);
        assertEquals("0.00", MlbPitchingMetric.ERA.format(zero));
        assertFalse(MlbPitchingMetric.WHIP.available(zero));
        assertFalse(MlbPitchingMetric.K_BB.available(zero));
        assertFalse(MlbPitchingMetric.W_PERCENT.available(zero));
    }

    @Test
    void comparesAllRatiosBeforeRoundingAndOverflow() {
        // 実データと同じ表示防御率でも、整数比の差を保持します。
        var a = parse("{\"outs\":390,\"earnedRuns\":25}");
        var b = parse("{\"outs\":187,\"earnedRuns\":12}");
        assertEquals("1.73", MlbPitchingMetric.ERA.format(a));
        assertEquals("1.73", MlbPitchingMetric.ERA.format(b));
        assertTrue(MlbPitchingMetric.ERA.compareValid(a, b) < 0);

        // 加算や交差乗算で整数範囲を超えても全7指標の大小関係を維持します。
        var large = parse("""
                {"outs":2147483647,"earnedRuns":2147483647,"hits":2147483647,"baseOnBalls":2147483646,
                 "strikeOuts":2147483647,"wins":2147483647,"losses":2147483646}
                """);
        var smaller = parse("""
                {"outs":2147483647,"earnedRuns":2147483646,"hits":2147483646,"baseOnBalls":2147483645,
                 "strikeOuts":2147483645,"wins":2147483646,"losses":2147483647}
                """);
        for (var metric : MlbPitchingMetric.values()) {
            if (metric.fraction()) {
                assertTrue(metric.compareValid(large, smaller) > 0, metric.name());
            }
        }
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
    void rejectsInvalidPlayerIdentifiersAndWrongPool() {
        // 欠損・負数・文字列・重複の識別子と別の母集団を拒否します。
        String row = row(1, 1);
        var source = api(new MlbApiThrottle(), page(1, row(-1, 1)),
                page(1, row.replace("\"id\":1,", "\"id\":\"1\",")),
                page(1, row.replace("\"id\":1,", "")), page(2, row, row),
                page(1, row).replace("\"totalSplits\"", "\"playerPool\":\"QUALIFIED\",\"totalSplits\""));
        for (int i = 0; i < 5; i++) {
            assertThrows(IllegalStateException.class, () -> source.stats(KEY, false, Deadline.after(Duration.ofSeconds(5))));
        }
        assertEquals(5, calls.size());
    }

    @Test
    void cancelsUnfinishedBody() {
        // 本文未着時に待機を打ち切り、通信の取消を要求します。
        var pending = new CompletableFuture<HttpResponse<byte[]>>();
        doReturn(pending).when(client).sendAsync(any(), any());
        var source = new MlbPitchingRankingApiService(client, mapper, new MlbApiThrottle());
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
    private byte[] gzip(byte[] body) throws IOException {
        // テストごとに正常なgzipストリームを生成します。
        var bytes = new ByteArrayOutputStream();
        try (var gzip = new GZIPOutputStream(bytes)) {
            gzip.write(body);
        }
        return bytes.toByteArray();
    }

    @Test
    @SuppressWarnings("unchecked")
    void readsGzipAndRequestsCompression() throws IOException {
        // 圧縮したページを受信させ、展開後のJSONと送信ヘッダーを検証します。
        byte[] body = gzip(page(1, row(1, 1)).getBytes(StandardCharsets.UTF_8));
        HttpResponse<byte[]> response = mock(HttpResponse.class);
        when(response.body()).thenReturn(body);
        when(response.statusCode()).thenReturn(200);
        when(response.headers()).thenReturn(HttpHeaders.of(Map.of("Content-Encoding", List.of("gzip")), (k,v) -> true));
        doAnswer(call -> {
            calls.add(call.getArgument(0));
            return CompletableFuture.completedFuture(response);
        }).when(client).sendAsync(any(), any());
        var api = new MlbPitchingRankingApiService(client, mapper, new MlbApiThrottle());
        assertEquals(1, api.stats(KEY, false, Deadline.after(Duration.ofSeconds(10))).size());
        assertEquals("gzip", calls.getFirst().headers().firstValue("Accept-Encoding").orElseThrow());
    }

    @Test
    void checksCrcEncodingDeadlineAndExpandedLimit() throws IOException {
        // 圧縮率の高いデータを使い、受信上限と独立に展開上限を検査します。
        var deadline = Deadline.after(Duration.ofSeconds(15));
        var encoding = List.of("gzip");
        int max = MlbPitchingRankingApiService.DECODED_LIMIT;
        byte[] exact = gzip(new byte[max]);
        assertEquals(max, MlbPitchingRankingApiService.decode(exact, encoding, deadline).length);
        byte[] excess = gzip(new byte[max + 1]);
        assertThrows(IllegalStateException.class, () -> MlbPitchingRankingApiService.decode(excess, encoding, deadline));
        assertThrows(IllegalStateException.class, () -> MlbPitchingRankingApiService.decode(exact, encoding,
                Deadline.after(Duration.ZERO)));
        assertThrows(IllegalStateException.class, () -> MlbPitchingRankingApiService.decode(exact, List.of("br"), deadline));
        assertThrows(IllegalStateException.class, () -> MlbPitchingRankingApiService.decode(exact,
                List.of("gzip", "gzip"), deadline));
        assertThrows(IllegalStateException.class, () -> MlbPitchingRankingApiService.decode(
                java.util.Arrays.copyOf(exact, exact.length - 1), encoding, deadline));
        exact[exact.length - 8] ^= 1;
        assertThrows(IllegalStateException.class, () -> MlbPitchingRankingApiService.decode(exact, encoding, deadline));
    }

    @Test
    void enforcesWireLimitAcrossChunks() {
        // 合計8MiBちょうどの受信を許可し、次の1バイトで購読を解除します。
        int max = MlbPitchingRankingApiService.WIRE_LIMIT;
        var exact = new MlbPitchingRankingApiService.LimitedBody();
        exact.onSubscribe(mock(Flow.Subscription.class));
        exact.onNext(List.of(ByteBuffer.allocate(max)));
        exact.onComplete();
        assertEquals(max, exact.getBody().toCompletableFuture().join().length);
        var excess = new MlbPitchingRankingApiService.LimitedBody();
        var subscription = mock(Flow.Subscription.class);
        excess.onSubscribe(subscription);
        excess.onNext(List.of(ByteBuffer.allocate(max - 1)));
        excess.onNext(List.of(ByteBuffer.allocate(1), ByteBuffer.allocate(1)));
        verify(subscription).cancel();
        assertTrue(excess.getBody().toCompletableFuture().isCompletedExceptionally());
    }
}
