package uechi;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentMatchers;
import org.springframework.ui.ExtendedModelMap;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 【ソースファイル名】
 * MlbPostseasonServiceTests.java
 *
 * 【概要】
 * 固定JSONを使い、ポストシーズンの解析・表示順・通信エラーを確認するクラスです。
 * 正常試合の勝敗集計と、不完全・矛盾するデータから勝者を確定しないことも確認します。
 *
 * 【作成日】2026-11-29
 * 【最終更新日】2026-12-01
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
                mock(MlbTeamService.class), mock(MlbPlayerService.class), postseason,
                mock(uechi.assets.MlbAssetModelAssembler.class));
        when(postseason.getPostseasonSeries(2025)).thenReturn(List.of());
        var model = new ExtendedModelMap();
        assertEquals("mlb-postseason", controller.postseason(null, model));
        assertEquals(2025, model.get("season"));
        assertEquals(List.of(), model.get("series"));
        when(postseason.getPostseasonSeries(2025)).thenThrow(new IllegalStateException());
        var failed = new ExtendedModelMap();
        assertEquals("mlb-postseason", controller.postseason(null, failed));
        assertEquals(2025, failed.get("season"));
        assertTrue(failed.containsAttribute("errorMessage"));
    }

    private ObjectNode winningGame(long pk, int number, int maximum, boolean firstAway, boolean firstWins) {
        // チーム113と119のHome・Awayを入れ替え、booleanの勝者フラグと0点を含む試合を作成します。
        long awayId = firstAway ? 113 : 119;
        long homeId = firstAway ? 119 : 113;
        boolean awayWins = firstAway == firstWins;
        return (ObjectNode) new JsonMapper().readTree("""
                {"gamePk":%d,"seriesGameNumber":%d,"gamesInSeries":%d,
                 "gameDate":"2025-10-01T01:08:00Z","seriesDescription":"NL Test Series",
                 "status":{"abstractGameState":"Final","codedGameState":"F",
                           "detailedState":"Final","statusCode":"F"},
                 "teams":{"away":{"team":{"id":%d,"name":"%s"},"score":%d,"isWinner":%s},
                          "home":{"team":{"id":%d,"name":"%s"},"score":%d,"isWinner":%s}}}
                """.formatted(pk, number, maximum, awayId, awayId == 113 ? "Reds" : "Dodgers",
                        awayWins ? 1 : 0, awayWins, homeId, homeId == 113 ? "Reds" : "Dodgers",
                        awayWins ? 0 : 1, !awayWins));
    }

    private MlbPostseasonSeries summarize(String type, String games) throws Exception {
        // 固定JSONを既存のAPI解析経路へ渡し、シリーズの集計結果を返します。
        respond(200, "{\"series\":[" + entry("test", type, "NL Test Series", games) + "]}");
        return service.getPostseasonSeries(2025).getFirst();
    }

    private MlbPostseasonSeries withUnknownGame(ObjectNode unknown) throws Exception {
        // 不明な1試合に正常な2勝を加え、必要勝数へ到達しても確定してはいけない状況を作成します。
        return summarize("F", unknown + "," + winningGame(2, 2, 3, false, false)
                + "," + winningGame(3, 3, 3, true, false));
    }

    private void assertUnconfirmed(MlbPostseasonSeries series) {
        // 不明・矛盾がある場合はIDと名前のどちらにも勝者が設定されないことを確認します。
        assertTrue(series.isResultsUncertain());
        assertFalse(series.isWinnerConfirmed());
        assertNull(series.getWinnerTeamId());
        assertNull(series.getWinnerTeamName());
    }

    @ParameterizedTest
    @CsvSource({"F,2,0", "F,2,1", "D,3,1", "L,4,0", "W,4,3"})
    void countsRoundWinsByTeamIdAndMatchesWinnerName(String type, int wins, int losses) throws Exception {
        // 各ラウンドの正常な決着を、Home・Awayを交互に入れ替えた試合で確認します。
        var jsonGames = new java.util.ArrayList<String>();
        for (int index = 0; index < wins + losses; index++) {
            jsonGames.add(winningGame(index + 1, index + 1, wins * 2 - 1,
                    index % 2 == 0, index < losses).toString());
        }
        var series = summarize(type, String.join(",", jsonGames));
        assertEquals(losses, series.getTeam1Wins());
        assertEquals(wins, series.getTeam2Wins());
        assertEquals(119L, series.getWinnerTeamId());
        assertEquals("Dodgers", series.getWinnerTeamName());
        assertTrue(series.isWinnerConfirmed());
        assertFalse(series.isResultsUncertain());
        assertNotEquals(series.getGames().getLast().getHomeIsWinner(),
                series.getGames().getLast().getAwayIsWinner());
        assertTrue(series.getGames().getLast().isCompleted());
        assertEquals(wins * 2 - 1, series.getGames().getLast().getGamesInSeries());
    }

    @ParameterizedTest
    @ValueSource(strings = {"abstractGameState", "codedGameState", "detailedState", "statusCode"})
    void unfinishedOrInconsistentStatusCannotContribute(String field) throws Exception {
        // 終了状態の各項目が一致しない場合は、その試合を集計しないことを確認します。
        var game = winningGame(1, 1, 3, true, false);
        ((ObjectNode) game.path("status")).put(field, "In Progress");
        var series = withUnknownGame(game);
        assertEquals(2, series.getTeam2Wins());
        assertFalse(series.getGames().getFirst().isCompleted());
        assertUnconfirmed(series);
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "null", "\"true\"", "1", "{}", "[]"})
    void missingAndNonBooleanWinnerFlagsStayUnknown(String value) throws Exception {
        // trueに見える文字列や数値も含め、boolean以外の勝者フラグをnullとして扱います。
        var game = winningGame(1, 1, 3, true, false);
        var home = (ObjectNode) game.path("teams").path("home");
        if ("missing".equals(value)) {
            home.remove("isWinner");
        } else {
            home.set("isWinner", new JsonMapper().readTree(value));
        }
        var series = withUnknownGame(game);
        assertNull(series.getGames().getFirst().getHomeIsWinner());
        assertEquals(Boolean.FALSE, series.getGames().getFirst().getAwayIsWinner());
        assertEquals(2, series.getTeam2Wins());
        assertUnconfirmed(series);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void equalWinnerFlagsCannotDeclareWinner(boolean both) throws Exception {
        // 両方trueと両方falseのどちらも、判定不能な試合として扱います。
        var game = winningGame(1, 1, 3, true, false);
        ((ObjectNode) game.path("teams").path("away")).put("isWinner", both);
        ((ObjectNode) game.path("teams").path("home")).put("isWinner", both);
        assertUnconfirmed(withUnknownGame(game));
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "-1", "1", "2", "\"0\"", "0.0", "2147483648"})
    void missingInvalidTiedOrContradictoryScoresCannotDeclareWinner(String value) throws Exception {
        // 欠損・負数・同点・フラグと逆の得点・不正型を補正せず、不明として扱います。
        var game = winningGame(1, 1, 3, true, false);
        ((ObjectNode) game.path("teams").path("away")).set("score", new JsonMapper().readTree(value));
        var series = withUnknownGame(game);
        assertEquals(2, series.getTeam2Wins());
        assertUnconfirmed(series);
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "0", "-1", "\"113\"", "113.0", "119", "9223372036854775808"})
    void missingInvalidOrIdenticalTeamIdsCannotDeclareWinner(String value) throws Exception {
        // 正の整数でないIDと両側が同じIDの試合は、勝者を推測しないことを確認します。
        var game = winningGame(1, 1, 3, true, false);
        ((ObjectNode) game.path("teams").path("away").path("team"))
                .set("id", new JsonMapper().readTree(value));
        var series = withUnknownGame(game);
        assertEquals(2, series.getTeam2Wins());
        assertUnconfirmed(series);
    }

    @Test
    void missingTeamInformationDoesNotPreventOtherGamesBeingCounted() throws Exception {
        // 片方のチーム情報が丸ごとない場合も、正常な他の試合の勝数は保持します。
        var game = winningGame(1, 1, 3, true, false);
        ((ObjectNode) game.path("teams")).remove("away");
        var series = withUnknownGame(game);
        assertEquals(2, series.getTeam2Wins());
        assertUnconfirmed(series);
    }

    @Test
    void identicalDuplicateIsCountedOnce() throws Exception {
        // 同一シリーズの完全一致する重複は1件にまとめ、正しい2勝0敗を維持します。
        var game = winningGame(1, 1, 3, true, false);
        var series = summarize("F", game + "," + game + "," + winningGame(2, 2, 3, false, false));
        assertEquals(2, series.getGames().size());
        assertEquals(2, series.getTeam2Wins());
        assertEquals(119L, series.getWinnerTeamId());
        assertFalse(series.isResultsUncertain());
    }

    @Test
    void conflictingDuplicateIsExcludedRegardlessOfEntryOrder() throws Exception {
        // 同じ試合IDの内容が食い違う場合は、先に出た内容へ依存せずその試合を除外します。
        var first = winningGame(1, 1, 3, true, false);
        var conflict = winningGame(1, 1, 3, true, true);
        for (String duplicates : List.of(first + "," + conflict, conflict + "," + first)) {
            var series = summarize("F", duplicates + "," + winningGame(2, 2, 3, false, false));
            assertEquals(0, series.getTeam1Wins());
            assertEquals(1, series.getTeam2Wins());
            assertUnconfirmed(series);
        }
    }

    @Test
    void sharedGameAcrossSeriesIsExcludedFromBoth() throws Exception {
        // 別シリーズに重複した試合は両方で除外し、片方だけが先に集計されることを防ぎます。
        var shared = winningGame(1, 1, 3, true, false);
        respond(200, "{\"series\":[" + entry("first", "F", "NL Test", shared + "," + winningGame(2, 2, 3, false, false))
                + "," + entry("second", "F", "NL Test", shared + "," + winningGame(3, 2, 3, false, false)) + "]}");
        for (var series : service.getPostseasonSeries(2025)) {
            assertEquals(1, series.getTeam2Wins());
            assertUnconfirmed(series);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "null", "5", "\"3\""})
    void missingOrContradictorySeriesLengthCannotDeclareWinner(String value) throws Exception {
        // 最大試合数の欠損・不正型・WCと異なる形式では、確認済み2勝と勝者確定を区別します。
        var game = winningGame(1, 1, 3, true, false);
        if ("missing".equals(value)) {
            game.remove("gamesInSeries");
        } else {
            game.set("gamesInSeries", new JsonMapper().readTree(value));
        }
        var series = summarize("F", game + "," + winningGame(2, 2, 3, false, false));
        assertEquals(2, series.getTeam2Wins());
        assertUnconfirmed(series);
    }

    @Test
    void unknownRoundCannotDeclareWinner() throws Exception {
        // 対応年度でも未知のラウンドへ既知の形式を無条件に適用しないことを確認します。
        String games = winningGame(1, 1, 3, true, false) + "," + winningGame(2, 2, 3, false, false);
        assertUnconfirmed(summarize("X", games));
    }

    @Test
    void shortSeriesAndEmptyArrayKeepWinnerUndecided() throws Exception {
        // 正常な1勝だけでは決着とせず、空配列でも勝者を設定しないことを確認します。
        var shortSeries = summarize("F", winningGame(1, 1, 3, true, false).toString());
        assertEquals(1, shortSeries.getTeam2Wins());
        assertFalse(shortSeries.isResultsUncertain());
        assertFalse(shortSeries.isWinnerConfirmed());
        assertNull(shortSeries.getWinnerTeamName());
        var empty = summarize("F", "");
        assertEquals(0, empty.getTeam1Wins());
        assertEquals(0, empty.getTeam2Wins());
        assertUnconfirmed(empty);
    }

    @Test
    void extraGamesAfterClinchingAndMissingGameNumbersAreUncertain() throws Exception {
        // 決着後に追加試合がある場合と試合番号に欠落がある場合を矛盾として扱います。
        String twoWins = winningGame(1, 1, 3, true, false) + "," + winningGame(2, 2, 3, false, false);
        assertUnconfirmed(summarize("F", twoWins + "," + winningGame(3, 3, 3, true, true)));
        assertUnconfirmed(summarize("F", winningGame(1, 1, 3, true, false) + ","
                + winningGame(3, 3, 3, false, false)));
    }

    @Test
    void firstTeamWinnerKeepsMatchingIdAndName() throws Exception {
        // ID順で1番目のチームが勝つ場合も、勝者IDと名前を正しく対応させます。
        var series = summarize("F", winningGame(1, 1, 3, true, true) + ","
                + winningGame(2, 2, 3, false, true));
        assertEquals(2, series.getTeam1Wins());
        assertEquals(0, series.getTeam2Wins());
        assertEquals(113L, series.getWinnerTeamId());
        assertEquals("Reds", series.getWinnerTeamName());
        assertFalse(series.isResultsUncertain());
    }

    @ParameterizedTest
    @CsvSource({"gameType,D", "season,2024"})
    void gameMetadataContradictionsKeepWinnerUnconfirmed(String field, String value) throws Exception {
        // 試合とシリーズで年度やラウンドが食い違う場合は、勝者を確定しないことを確認します。
        var game = winningGame(1, 1, 3, true, false);
        game.put(field, value);
        assertUnconfirmed(summarize("F", game + "," + winningGame(2, 2, 3, false, false)));
    }

    @Test
    void thirdTeamAndMissingTeamNameCannotProduceAConfirmedWinner() throws Exception {
        // 3チーム目の混入やチーム名の欠損は矛盾・情報不足として安全に表示します。
        var thirdTeam = winningGame(1, 1, 3, true, false);
        ((ObjectNode) thirdTeam.path("teams").path("away").path("team")).put("id", 120);
        assertUnconfirmed(withUnknownGame(thirdTeam));
        var first = winningGame(1, 1, 3, true, false);
        var second = winningGame(2, 2, 3, false, false);
        ((ObjectNode) first.path("teams").path("home").path("team")).remove("name");
        ((ObjectNode) second.path("teams").path("away").path("team")).remove("name");
        assertUnconfirmed(summarize("F", first + "," + second));
    }

    private JsonNode fixture(int season) throws Exception {
        // 2026年12月1日に公式APIから取得した未加工JSONを読み込みます。
        try (var input = getClass().getResourceAsStream("/postseason/" + season + ".json")) {
            assertNotNull(input);
            return new JsonMapper().readTree(new String(input.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private ObjectNode fixtureSeries(int season, String id) throws Exception {
        // 指定した実APIのシリーズを取り出し、各テストで独立して変更できるようにします。
        for (JsonNode item : fixture(season).path("series")) {
            if (id.equals(item.path("series").path("id").asString())) {
                return (ObjectNode) item;
            }
        }
        throw new AssertionError("シリーズがありません: " + id);
    }

    private MlbPostseasonSeries replaySeries(int season, JsonNode entry) throws Exception {
        // 固定レスポンスをHTTPモック経由で解析し、実際の公開メソッドの結果を返します。
        respond(200, "{\"series\":[" + entry + "]}");
        return service.getPostseasonSeries(season).getFirst();
    }

    private ObjectNode findGame(JsonNode entry, long pk, String state) {
        // 試合IDと状態に対応するレコードを探し、延期前と振替後を区別します。
        for (JsonNode game : entry.path("games")) {
            if (game.path("gamePk").asLong() == pk
                    && state.equals(game.path("status").path("detailedState").asString())) {
                return (ObjectNode) game;
            }
        }
        throw new AssertionError("試合がありません: " + pk + " " + state);
    }

    private void assertYearResults(int season, List<MlbPostseasonSeries> series) {
        // 調査済みの55シリーズについて、APIの集計値に依存せずID別の勝数を照合します。
        Map<Integer, String> expected = Map.of(
                2022, "W_1:117:4:143:2 F_2:136:2:141:0 F_1:114:2:139:0 F_4:121:1:135:2 F_3:138:0:143:2 "
                        + "D_2:114:2:147:3 D_1:117:3:136:0 D_4:143:3:144:1 D_3:119:1:135:3 L_2:135:1:143:4 L_1:117:4:147:0",
                2023, "W_1:109:1:140:4 F_2:139:0:140:2 F_1:141:0:142:2 F_4:143:2:146:0 F_3:109:2:158:0 "
                        + "D_2:117:3:142:1 D_1:110:0:140:3 D_4:109:3:119:0 D_3:143:3:144:1 L_1:117:3:140:4 L_2:109:4:143:3",
                2024, "W_1:119:4:147:1 F_2:110:0:118:2 F_1:116:2:117:0 F_4:135:2:144:0 F_3:121:2:158:1 "
                        + "D_2:114:3:116:2 D_1:118:1:147:3 D_4:121:3:143:1 D_3:119:3:135:2 L_2:119:4:121:2 L_1:114:1:147:4",
                2025, "W_1:119:4:141:3 F_2:111:1:147:2 F_1:114:1:116:2 F_4:112:2:135:1 F_3:113:0:119:2 "
                        + "D_2:116:2:136:3 D_1:141:3:147:1 D_4:119:3:143:1 D_3:112:2:158:3 L_1:136:3:141:4 L_2:119:4:158:0",
                2026, "W_1:139:1:158:4 F_2:111:0:147:2 F_1:117:0:145:2 F_4:112:0:135:2 F_3:143:1:144:2 "
                        + "D_2:114:3:145:2 D_1:139:3:147:0 D_4:119:3:144:1 D_3:135:1:158:3 L_2:119:0:158:4 L_1:114:2:139:4");
        assertEquals(11, series.size());
        assertEquals(Map.of(2022, 40, 2023, 41, 2024, 43, 2025, 47, 2026, 40).get(season).intValue(),
                series.stream().mapToInt(s -> s.getGames().size()).sum());
        for (String item : expected.get(season).split(" ")) {
            String[] values = item.split(":");
            var actual = series.stream().filter(s -> values[0].equals(s.getApiSeriesId())).findFirst().orElseThrow();
            long firstId = Long.parseLong(values[1]);
            long secondId = Long.parseLong(values[3]);
            int firstWins = Integer.parseInt(values[2]);
            int secondWins = Integer.parseInt(values[4]);
            assertEquals(firstId, actual.getTeam1Id(), item);
            assertEquals(secondId, actual.getTeam2Id(), item);
            assertEquals(firstWins, actual.getTeam1Wins(), item);
            assertEquals(secondWins, actual.getTeam2Wins(), item);
            assertEquals(firstWins > secondWins ? firstId : secondId, actual.getWinnerTeamId(), item);
            assertEquals(firstWins > secondWins ? actual.getTeam1Name() : actual.getTeam2Name(),
                    actual.getWinnerTeamName(), item);
            assertTrue(actual.isWinnerConfirmed(), item);
            assertFalse(actual.isResultsUncertain(), item);
            assertEquals(actual.getGames().size(), actual.getGames().stream().map(MlbPostseasonGame::getGamePk).distinct().count());
            assertTrue(actual.getGames().stream().allMatch(MlbPostseasonGame::isCompleted));
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {2022, 2023, 2024, 2025, 2026})
    void recordedApiResultsConfirmAll55Series(int season) throws Exception {
        // 保存した実APIを通常のHTTP解析経路へ渡し、5年間の勝数と勝者を回帰確認します。
        respond(200, fixture(season).toString());
        assertYearResults(season, service.getPostseasonSeries(season));
    }

    @ParameterizedTest
    @EnabledIfSystemProperty(named = "mlb.live", matches = "true")
    @ValueSource(ints = {2022, 2023, 2024, 2025, 2026})
    void liveApiResultsConfirmAll55Series(int season) {
        // 明示的に有効化した場合だけ実通信し、現在のAPIを保存済みの期待勝数と照合します。
        var live = new MlbPostseasonService(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build(),
                new JsonMapper());
        assertYearResults(season, live.getPostseasonSeries(season));
    }

    @ParameterizedTest
    @CsvSource({"W_1,715722,3,7,117,4,2", "D_2,715752,2,5,147,2,3", "D_2,715749,5,5,147,2,3"})
    void normalizes2022Postponements(String id, long pk, int number, int count,
            long winner, int firstWins, int secondWins) throws Exception {
        // 2022年の3組で振替日時の相互一致と、延期前を二重表示しないことを確認します。
        var entry = fixtureSeries(2022, id);
        var old = findGame(entry, pk, "Postponed");
        var replacement = findGame(entry, pk, "Final");
        assertEquals(old.path("rescheduleDate"), replacement.path("gameDate"));
        assertEquals(old.path("gameDate"), replacement.path("rescheduledFrom"));
        var actual = replaySeries(2022, entry);
        assertEquals(count - ("W_1".equals(id) ? 1 : 0), actual.getGames().size());
        assertEquals(1, actual.getGames().stream().filter(g -> g.getGamePk() == pk).count());
        assertEquals(number, actual.getGames().stream().filter(g -> g.getGamePk() == pk).findFirst().orElseThrow().getSeriesGameNumber());
        assertEquals(firstWins, actual.getTeam1Wins());
        assertEquals(secondWins, actual.getTeam2Wins());
        assertEquals(winner, actual.getWinnerTeamId());
        assertFalse(actual.isResultsUncertain());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void normalizesRenumbered2026GameRegardlessOfOrder(boolean reverse) throws Exception {
        // 第4戦から第5戦への変更を補正せず採用し、別IDの第4戦と正しい6試合を保持します。
        var entry = fixtureSeries(2026, "L_1");
        assertEquals(4, findGame(entry, 849817, "Postponed").path("seriesGameNumber").asInt());
        var replacement = findGame(entry, 849817, "Final");
        assertEquals(5, replacement.path("seriesGameNumber").asInt());
        if (reverse) {
            ArrayNode reversed = new JsonMapper().createArrayNode();
            for (int i = entry.path("games").size() - 1; i >= 0; i--) {
                reversed.add(entry.path("games").get(i));
            }
            entry.set("games", reversed);
        }
        var actual = replaySeries(2026, entry);
        assertEquals(List.of(1, 2, 3, 4, 5, 6), actual.getGames().stream().map(MlbPostseasonGame::getSeriesGameNumber).toList());
        assertEquals(849816, actual.getGames().get(3).getGamePk());
        assertEquals(849817, actual.getGames().get(4).getGamePk());
        assertEquals("2026-10-19 06:08:00", actual.getGames().get(4).getGameDateJst());
        assertEquals(2, actual.getTeam1Wins());
        assertEquals(4, actual.getTeam2Wins());
        assertEquals(139L, actual.getWinnerTeamId());
        assertFalse(actual.isResultsUncertain());
    }

    @ParameterizedTest
    @ValueSource(strings = {"forwardDate", "backwardDate", "missingDate", "invalidDate", "team",
            "sameTeam", "season", "round", "oldStatus", "finalStatus", "score", "multipleFinal",
            "number", "afterClinch", "missingMetadata", "length"})
    void unprovenReschedulesNeverContributeOrConfirmWinner(String defect) throws Exception {
        // 振替の根拠やシリーズ全体が不正な場合は、候補を勝数に加えず勝者を未確定にします。
        var entry = fixtureSeries(2026, "L_1");
        var old = findGame(entry, 849817, "Postponed");
        var replacement = findGame(entry, 849817, "Final");
        switch (defect) {
            case "forwardDate" -> old.put("rescheduleDate", "2026-10-19T21:08:00Z");
            case "backwardDate" -> replacement.put("rescheduledFrom", "2026-10-16T00:00:00Z");
            case "missingDate" -> old.remove("rescheduleDate");
            case "invalidDate" -> old.put("rescheduleDate", "invalid");
            case "team" -> ((ObjectNode) old.path("teams").path("away").path("team")).put("id", 140);
            case "sameTeam" -> ((ObjectNode) old.path("teams").path("away").path("team")).put("id", 114);
            case "season" -> old.put("season", "2025");
            case "round" -> old.put("gameType", "W");
            case "oldStatus" -> ((ObjectNode) old.path("status")).put("detailedState", "Cancelled");
            case "finalStatus" -> ((ObjectNode) replacement.path("status")).put("statusCode", "I");
            case "score" -> ((ObjectNode) replacement.path("teams").path("away")).put("score", 0);
            case "multipleFinal" -> {
                var conflict = replacement.deepCopy();
                conflict.put("description", "conflicting final");
                ((ArrayNode) entry.path("games")).add(conflict);
            }
            case "number" -> replacement.put("seriesGameNumber", 4);
            case "afterClinch" -> {
                var extra = findGame(entry, 849815, "Final").deepCopy();
                extra.put("gamePk", 999999);
                extra.put("seriesGameNumber", 7);
                ((ArrayNode) entry.path("games")).add(extra);
            }
            case "missingMetadata" -> old.remove("season");
            case "length" -> old.put("gamesInSeries", 5);
            default -> throw new AssertionError(defect);
        }
        var actual = replaySeries(2026, entry);
        assertUnconfirmed(actual);
        assertEquals(2, actual.getTeam1Wins());
        assertEquals("afterClinch".equals(defect) ? 4 : 3, actual.getTeam2Wins());
    }

    @Test
    void exactDuplicatesAroundRescheduleStillCountOnce() throws Exception {
        // 延期前と振替後に完全一致の重複があっても、一意な振替先を1試合だけ採用します。
        var entry = fixtureSeries(2026, "L_1");
        var old = findGame(entry, 849817, "Postponed").deepCopy();
        var replacement = findGame(entry, 849817, "Final").deepCopy();
        ((ArrayNode) entry.path("games")).add(old).add(replacement);
        var actual = replaySeries(2026, entry);
        assertEquals(6, actual.getGames().size());
        assertEquals(4, actual.getTeam2Wins());
        assertEquals(139L, actual.getWinnerTeamId());
    }

    @Test
    void rescheduledGameSharedAcrossSeriesIsExcluded() throws Exception {
        // 正当な振替関係があっても別シリーズに同じIDがある場合は両方の集計から除外します。
        var first = fixtureSeries(2026, "L_1");
        var second = first.deepCopy();
        ((ObjectNode) second.path("series")).put("id", "L_other");
        respond(200, "{\"series\":[" + first + "," + second + "]}");
        for (var actual : service.getPostseasonSeries(2026)) {
            assertUnconfirmed(actual);
            assertEquals(0, actual.getTeam1Wins());
            assertEquals(0, actual.getTeam2Wins());
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {2021, 2027, 0, -1, 1876, Integer.MIN_VALUE, Integer.MAX_VALUE})
    void unsupportedSeasonsNeverSendHttp(int season) {
        // 未対応年度を通信前に拒否し、HTTPクライアントへ一度もアクセスしないことを確認します。
        assertThrows(IllegalStateException.class, () -> service.getPostseasonSeries(season));
        verifyNoInteractions(client);
    }

    @Test
    void seasonRulesExposeOnlyRegisteredFormats() {
        // 次工程でも使える年度一覧とラウンド別の必要勝数が同じ定義に基づくことを確認します。
        assertEquals(List.of(2026, 2025, 2024, 2023, 2022), MlbPostseasonRules.supportedSeasons());
        assertThrows(UnsupportedOperationException.class, () -> MlbPostseasonRules.supportedSeasons().clear());
        for (int season : MlbPostseasonRules.supportedSeasons()) {
            assertTrue(MlbPostseasonRules.supports(season));
            assertEquals(2, MlbPostseasonRules.requiredWins(season, "F"));
            assertEquals(3, MlbPostseasonRules.requiredWins(season, "D"));
            assertEquals(4, MlbPostseasonRules.requiredWins(season, "L"));
            assertEquals(4, MlbPostseasonRules.requiredWins(season, "W"));
            assertEquals(0, MlbPostseasonRules.requiredWins(season, "X"));
        }
        assertFalse(MlbPostseasonRules.supports(2027));
        assertEquals(0, MlbPostseasonRules.requiredWins(2027, "W"));
    }
}
