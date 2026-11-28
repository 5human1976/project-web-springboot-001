package uechi;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.ui.ExtendedModelMap;
import tools.jackson.databind.json.JsonMapper;

/**
 * 【ソースファイル名】
 * MlbPostseasonServiceTests.java
 *
 * 【概要】
 * 固定JSONを使い、ポストシーズンの解析・表示順・通信エラーを確認するクラスです。
 *
 * 【作成日】2026-11-29
 * 【最終更新日】2026-11-29
 *
 * @author masa
 * @version 1.0
 */
class MlbPostseasonServiceTests {
    private final HttpClient client = mock(HttpClient.class);
    private final MlbPostseasonService service = new MlbPostseasonService(client, new JsonMapper());

    @SuppressWarnings("unchecked")
    private void respond(int status, String body) throws Exception {
        // 指定したHTTPステータスと固定JSONを返すモックを設定します。
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        when(response.body()).thenReturn(body);
        when(client.send(any(HttpRequest.class),
                ArgumentMatchers.<HttpResponse.BodyHandler<String>>any())).thenReturn(response);
    }

    private String entry(String id, String type, String description, String games) {
        // 実APIと同じseriesメタデータとgames配列を組み立てます。
        return """
                {"series":{"id":"%s","gameType":"%s"},"games":[%s]}
                """.formatted(id, type, games.replace("DESCRIPTION", description));
    }

    private String game(long pk, int number) {
        // 試合番号とシリーズ内試合番号が異なるサンプルを作成します。
        return """
                {"gamePk":%d,"gameNumber":1,"seriesGameNumber":%d,
                 "gameDate":"2025-10-01T01:08:00Z","seriesDescription":"DESCRIPTION",
                 "status":{"detailedState":"Final"},
                 "teams":{"away":{"team":{"id":113,"name":"Reds"},"score":0},
                          "home":{"team":{"id":119,"name":"Dodgers"}}}}
                """.formatted(pk, number);
    }

    @Test
    void parsesSeriesGamesScoresAndJst() throws Exception {
        // 第2戦を先に返し、Home・Awayを入れ替えてもカードが変わらないことを確認します。
        String second = game(813068, 2).replace(
                "\"away\":{\"team\":{\"id\":113,\"name\":\"Reds\"},\"score\":0},",
                "\"away\":{\"team\":{\"id\":119,\"name\":\"Dodgers\"},\"score\":0},")
                .replace("\"home\":{\"team\":{\"id\":119,\"name\":\"Dodgers\"}}",
                        "\"home\":{\"team\":{\"id\":113,\"name\":\"Reds\"}}");
        respond(200, "{\"series\":[" + entry("F_3", "F", "NL Wild Card Series",
                second + "," + game(813069, 1)) + "]}");
        var result = service.getPostseasonSeries(2025);
        var series = result.get(0);
        assertEquals(2025, series.getSeason());
        assertEquals("F_3", series.getApiSeriesId());
        assertEquals("F", series.getGameType());
        assertEquals("NL", series.getLeagueCode());
        assertEquals(113L, series.getTeam1Id());
        assertEquals(119L, series.getTeam2Id());
        assertEquals(List.of(813069L, 813068L),
                series.getGames().stream().map(MlbPostseasonGame::getGamePk).toList());
        var first = series.getGames().get(0);
        assertEquals("2025-10-01 10:08:00", first.getGameDateJst());
        assertEquals("2025-10-01T01:08:00Z", first.getGameDate());
        assertEquals("Final", first.getStatus());
        assertEquals(0, first.getAwayScore());
        assertNull(first.getHomeScore());
        assertEquals(119L, series.getGames().get(1).getAwayTeamId());
        assertThrows(UnsupportedOperationException.class, () -> series.getGames().clear());
        verify(client).send(argThat(request -> request.method().equals("GET")
                && request.timeout().orElseThrow().equals(Duration.ofSeconds(20))
                && request.uri().toString().equals(
                    "https://statsapi.mlb.com/api/v1/schedule/postseason/series?season=2025&sportId=1")),
                ArgumentMatchers.<HttpResponse.BodyHandler<String>>any());
    }

    @Test
    void sortsLeaguesRoundsAndSeriesIndependentlyOfApiOrder() throws Exception {
        // WSやNLを先に返し、同一ラウンドのID順と分類不明の保持も確認します。
        String body = "{\"series\":[" + String.join(",",
                entry("W_1", "W", "World Series", game(1, 1)),
                entry("L_2", "L", "NL Championship Series", game(2, 1)),
                entry("F_2", "F", "AL Wild Card Series", game(3, 1)),
                entry("X_1", "X", "Unclassified", game(4, 1)),
                entry("D_3", "D", "NL Division Series", game(5, 1)),
                entry("L_1", "L", "AL Championship Series", game(6, 1)),
                entry("F_3", "F", "NL Wild Card Series", game(7, 1)),
                entry("D_1", "D", "AL Division Series", game(8, 1)),
                entry("F_1", "F", "AL Wild Card Series", game(9, 1))) + "]}";
        respond(200, body);
        var series = service.getPostseasonSeries(2025);
        assertEquals(List.of("F_1", "F_2", "D_1", "L_1", "F_3", "D_3", "L_2", "W_1", "X_1"),
                series.stream().map(MlbPostseasonSeries::getApiSeriesId).toList());
        assertEquals("UNKNOWN", series.get(8).getLeagueCode());
    }

    @Test
    void acceptsEmptyArraysAndMissingOptionalValues() throws Exception {
        // 正常な0件と、任意項目が欠けた試合をそれぞれ確認します。
        respond(200, "{\"series\":[]}");
        assertTrue(service.getPostseasonSeries(2025).isEmpty());
        respond(200, "{\"series\":[" + entry("F_1", "F", "", "") + "]}");
        var empty = service.getPostseasonSeries(2025).get(0);
        assertTrue(empty.getGames().isEmpty());
        assertEquals("UNKNOWN", empty.getLeagueCode());
        respond(200, "{\"series\":[" + entry("F_1", "F", "", "{\"gamePk\":1}") + "]}");
        var game = service.getPostseasonSeries(2025).get(0).getGames().get(0);
        assertNull(game.getSeriesGameNumber());
        assertNull(game.getAwayTeamId());
        assertNull(game.getAwayScore());
        assertEquals("-", game.getGameDateJst());
    }

    @Test
    void rejectsMalformedJsonAndRequiredStructures() throws Exception {
        // 必須配列・メタデータ・識別IDの欠落を正常な空結果と区別します。
        for (String body : List.of("invalid", "null", "{}", "{\"series\":{}}",
                "{\"series\":[{}]}", "{\"series\":[{\"series\":{\"id\":\"F_1\",\"gameType\":\"F\"}}]}",
                "{\"series\":[" + entry("F_1", "F", "", "{}") + "]}")) {
            respond(200, body);
            assertThrows(IllegalStateException.class, () -> service.getPostseasonSeries(2025), body);
        }
    }

    @Test
    void rejectsHttpErrors() throws Exception {
        // HTTP 200以外は解析せず取得失敗として通知することを確認します。
        respond(503, "{\"series\":[]}");
        var failure = assertThrows(IllegalStateException.class, () -> service.getPostseasonSeries(2025));
        assertInstanceOf(IOException.class, failure.getCause());
        assertTrue(failure.getCause().getMessage().contains("503"));
    }

    @Test
    void preservesIOExceptionCause() throws Exception {
        // 通信例外の原因を保持して通知することを確認します。
        var cause = new IOException("connection failed");
        when(client.send(any(HttpRequest.class),
                ArgumentMatchers.<HttpResponse.BodyHandler<String>>any())).thenThrow(cause);
        assertSame(cause, assertThrows(IllegalStateException.class,
                () -> service.getPostseasonSeries(2025)).getCause());
    }

    @Test
    void restoresInterruptStatus() throws Exception {
        // 割り込みフラグの復元を確認し、他のテストへ影響しないよう解除します。
        when(client.send(any(HttpRequest.class),
                ArgumentMatchers.<HttpResponse.BodyHandler<String>>any())).thenThrow(new InterruptedException());
        try {
            assertThrows(IllegalStateException.class, () -> service.getPostseasonSeries(2025));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void controllerUsesFixedSeasonAndHandlesFailure() {
        // 固定年度で呼び出し、取得失敗時も年度を保持することを確認します。
        var postseason = mock(MlbPostseasonService.class);
        var controller = new MlbController(mock(MlbGameService.class), mock(MlbStandingsService.class),
                mock(MlbTeamService.class), mock(MlbPlayerService.class), postseason);
        when(postseason.getPostseasonSeries(2025)).thenReturn(List.of());
        var model = new ExtendedModelMap();
        assertEquals("mlb-postseason", controller.postseason(model));
        assertEquals(2025, model.get("season"));
        assertEquals(List.of(), model.get("series"));
        when(postseason.getPostseasonSeries(2025)).thenThrow(new IllegalStateException());
        var failed = new ExtendedModelMap();
        assertEquals("mlb-postseason", controller.postseason(failed));
        assertEquals(2025, failed.get("season"));
        assertTrue(failed.containsAttribute("errorMessage"));
    }
}
