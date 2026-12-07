package uechi;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentMatchers;

import tools.jackson.databind.json.JsonMapper;

/**
 * 【ソースファイル名】
 * MlbTeamListServiceTests.java
 *
 * 【概要】
 * MLB球団一覧APIの要求、JSON変換、重複、異常応答の処理を確認します。
 * 外部APIへ接続せず、固定JSONとHTTPクライアントのモックを使用します。
 *
 * 【作成日】2026-12-07
 * 【最終更新日】2026-12-07
 *
 * @author masa
 * @version 1.0
 */
class MlbTeamListServiceTests {
    private boolean clearInterruptAfterTest;
    private final Map<HttpClient, HttpResponse<String>> responses = new IdentityHashMap<>();

    @AfterEach
    void clearInterruptFlag() {
        // 割り込み復元テストが後続テストへ影響しないよう状態を消去します。
        if (clearInterruptAfterTest) {
            Thread.interrupted();
            clearInterruptAfterTest = false;
        }
    }

    @Test
    void requestsMlbTeamsAndMapsAllFieldsInStableOrder() throws Exception {
        // 実際の通信をモック化し、任意項目を含む固定JSONを返します。
        var client = mock(HttpClient.class);
        var response = response(client, 200, """
                {"teams":[
                  {"id":119,"name":"Los Angeles Dodgers","teamName":"Dodgers","shortName":"LA Dodgers","abbreviation":"LAD","league":{"id":104,"name":"National League"},"division":{"id":203,"name":"National League West"},"venue":{"name":"Dodger Stadium"},"locationName":"Los Angeles","season":2026,"active":true},
                  {"id":120,"name":"Washington Nationals","teamName":"Nationals","shortName":"Washington","abbreviation":"WSH","league":{"id":104,"name":"National League"},"division":{"id":204,"name":"National League East"},"venue":{"name":"Nationals Park"},"locationName":"Washington","season":2026,"active":false},
                  {"id":110,"name":"Baltimore Orioles","teamName":"Orioles","shortName":"Baltimore","abbreviation":"BAL","league":{"id":103,"name":"American League"},"division":{"id":201,"name":"American League East"},"venue":{"name":"Oriole Park"},"locationName":"Baltimore","season":2026,"active":true}
                ]}
                """);
        var service = new MlbTeamService(client, new JsonMapper());

        // 球団名順に並び、活動状態falseも除外せず全フィールドを保持することを確認します。
        List<MlbTeamSummary> teams = service.getTeams();
        assertEquals(List.of("Baltimore Orioles", "Los Angeles Dodgers", "Washington Nationals"),
                teams.stream().map(MlbTeamSummary::getName).toList());
        assertEquals(119L, teams.get(1).getTeamId());
        assertEquals("Dodgers", teams.get(1).getTeamName());
        assertEquals("LA Dodgers", teams.get(1).getShortName());
        assertEquals("LAD", teams.get(1).getAbbreviation());
        assertEquals(104, teams.get(1).getLeagueId());
        assertEquals("National League", teams.get(1).getLeagueName());
        assertEquals(203, teams.get(1).getDivisionId());
        assertEquals("National League West", teams.get(1).getDivisionName());
        assertEquals("Dodger Stadium", teams.get(1).getVenueName());
        assertEquals("Los Angeles", teams.get(1).getLocationName());
        assertEquals(2026, teams.get(1).getSeason());
        assertEquals(Boolean.FALSE, teams.get(2).getActive());

        // 固定のMLB URLとGET、20秒の要求タイムアウトを確認します。
        verify(client).send(argThat(request -> request.uri().toString()
                        .equals("https://statsapi.mlb.com/api/v1/teams?sportId=1")
                        && request.method().equals("GET")
                        && request.timeout().orElseThrow().equals(Duration.ofSeconds(20))),
                ArgumentMatchers.<HttpResponse.BodyHandler<String>>any());
    }

    @Test
    void returnsEmptyArrayAndDoesNotAssumeThirtyTeams() throws Exception {
        // 空配列を正常な空結果として返します。
        var client = clientWithBody("{\"teams\":[]}");
        var service = new MlbTeamService(client, new JsonMapper());
        assertTrue(service.getTeams().isEmpty());

        // MLBの通常件数である30球団をすべて取得できることを確認します。
        List<String> entries = new ArrayList<>();
        for (int id = 1; id <= 30; id++) {
            entries.add(team(id, "Team " + id, 103, 200, "2026", "true"));
        }
        when(lastResponse(client).body()).thenReturn("{\"teams\":[" + String.join(",", entries) + "]}");
        assertEquals(30, service.getTeams().size());

        // 球団数を30件に固定せず、31件の有効なIDもそのまま保持します。
        entries.add(team(31, "Team 31", 103, 200, "2026", "true"));
        when(lastResponse(client).body()).thenReturn("{\"teams\":[" + String.join(",", entries) + "]}");
        assertEquals(31, service.getTeams().size());
    }

    @Test
    void requiresTeamsArrayButAcceptsMissingOptionalValues() throws Exception {
        // teams欠損や配列以外を取得失敗として扱います。
        var client = clientWithBody("{}");
        var service = new MlbTeamService(client, new JsonMapper());
        assertThrows(IllegalStateException.class, service::getTeams);
        when(lastResponse(client).body()).thenReturn("{\"teams\":{}}");
        assertThrows(IllegalStateException.class, service::getTeams);

        // 任意項目が欠損・不正型でも表示用ハイフンとnullで保持します。
        when(lastResponse(client).body()).thenReturn("""
                {"teams":[{"id":119,"league":{"id":104},"division":{"id":203},"season":"2026","active":"true"}]}
                """);
        MlbTeamSummary team = service.getTeams().getFirst();
        assertEquals("-", team.getName());
        assertEquals("-", team.getVenueName());
        assertNull(team.getSeason());
        assertNull(team.getActive());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{}", "{\"id\":null,\"league\":{\"id\":103},\"division\":{\"id\":200}}",
            "{\"id\":\"119\",\"league\":{\"id\":103},\"division\":{\"id\":200}}",
            "{\"id\":0,\"league\":{\"id\":103},\"division\":{\"id\":200}}",
            "{\"id\":-1,\"league\":{\"id\":103},\"division\":{\"id\":200}}",
            "{\"id\":9223372036854775808,\"league\":{\"id\":103},\"division\":{\"id\":200}}"
    })
    void rejectsMissingInvalidAndOutOfRangeTeamIds(String entry) throws Exception {
        // 球団IDの欠損・型違い・非正数・long範囲外を拒否します。
        var service = serviceWithBody("{\"teams\":[" + entry + "]}");
        assertThrows(IllegalStateException.class, service::getTeams);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"id\":\"103\"}", "{\"id\":0}", "{\"id\":-1}",
            "{\"id\":2147483648}"})
    void rejectsMissingInvalidAndOutOfRangeLeagueIds(String league) throws Exception {
        // 必須リーグIDの欠損・型不正・正数以外を拒否します。
        var service = serviceWithBody("{\"teams\":[{\"id\":119,\"league\":" + league
                + ",\"division\":{\"id\":203}}]}");
        assertThrows(IllegalStateException.class, service::getTeams);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"id\":\"203\"}", "{\"id\":0}", "{\"id\":-1}",
            "{\"id\":2147483648}"})
    void rejectsMissingInvalidAndOutOfRangeDivisionIds(String division) throws Exception {
        // 必須地区IDの欠損・型不正・正数以外を拒否します。
        var service = serviceWithBody("{\"teams\":[{\"id\":119,\"league\":{\"id\":104},\"division\":"
                + division + "}]}");
        assertThrows(IllegalStateException.class, service::getTeams);
    }

    @Test
    void preservesUnknownPositiveLeagueAndDivisionIds() throws Exception {
        // 未知の正のリーグ・地区IDはServiceで破棄せず画面層へ渡します。
        var service = serviceWithBody("{\"teams\":[{\"id\":999,\"name\":\"New Club\","
                + "\"league\":{\"id\":999,\"name\":\"New League\"},"
                + "\"division\":{\"id\":999,\"name\":\"New Division\"}}]}");
        MlbTeamSummary team = service.getTeams().getFirst();
        assertEquals(999, team.getLeagueId());
        assertEquals(999, team.getDivisionId());
    }

    @Test
    void removesExactDuplicatesAndRejectsConflictingDuplicateIds() throws Exception {
        // 完全一致の同一球団は1件にまとめます。
        String entry = team(119, "Dodgers", 104, 203, "2026", "true");
        var client = clientWithBody("{\"teams\":[" + entry + "," + entry + "]}");
        var service = new MlbTeamService(client, new JsonMapper());
        assertEquals(1, service.getTeams().size());

        // 同じIDでも内容が異なる球団データは応答矛盾として拒否します。
        when(lastResponse(client).body()).thenReturn("{\"teams\":[" + entry + ","
                + team(119, "Different Name", 104, 203, "2026", "true") + "]}");
        assertThrows(IllegalStateException.class, service::getTeams);
    }

    @Test
    void usesTeamIdAsTieBreakerForEqualFormalNames() throws Exception {
        // 正式名称が同じ場合は球団IDで昇順を確定します。
        var service = serviceWithBody("{\"teams\":["
                + team(120, "Same Name", 104, 203, "2026", "true") + ","
                + team(119, "Same Name", 104, 203, "2026", "true") + "]}");
        assertEquals(List.of(119L, 120L), service.getTeams().stream().map(MlbTeamSummary::getTeamId).toList());
    }

    @Test
    void rejectsHttpErrorAndMalformedJson() throws Exception {
        // HTTP 200以外とJSON構文エラーを取得失敗として通知します。
        var client = clientWithBody("{\"teams\":[]}");
        var service = new MlbTeamService(client, new JsonMapper());
        when(lastResponse(client).statusCode()).thenReturn(503);
        assertThrows(IllegalStateException.class, service::getTeams);
        when(lastResponse(client).statusCode()).thenReturn(200);
        when(lastResponse(client).body()).thenReturn("{");
        assertThrows(IllegalStateException.class, service::getTeams);
    }

    @Test
    void wrapsCommunicationFailure() throws Exception {
        // 通信IOExceptionを既存方式のIllegalStateExceptionへ変換します。
        var client = mock(HttpClient.class);
        when(client.send(any(HttpRequest.class), ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
                .thenThrow(new IOException("network"));
        var service = new MlbTeamService(client, new JsonMapper());
        assertThrows(IllegalStateException.class, service::getTeams);
    }

    @Test
    void restoresInterruptStatusWhenRequestIsInterrupted() throws Exception {
        // HTTP要求が割り込まれた場合にスレッドの割り込み状態を復元します。
        var client = mock(HttpClient.class);
        when(client.send(any(HttpRequest.class), ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
                .thenThrow(new InterruptedException("interrupted"));
        var service = new MlbTeamService(client, new JsonMapper());
        assertThrows(IllegalStateException.class, service::getTeams);
        assertTrue(Thread.currentThread().isInterrupted());
        clearInterruptAfterTest = true;
    }

    private MlbTeamService serviceWithBody(String body) throws Exception {
        // 指定JSONを返すHTTPモックとServiceを作成します。
        return new MlbTeamService(clientWithBody(body), new JsonMapper());
    }

    private HttpClient clientWithBody(String body) throws Exception {
        // HTTP 200と指定JSONを返す共通モックを準備します。
        var client = mock(HttpClient.class);
        response(client, 200, body);
        return client;
    }

    private HttpResponse<String> response(HttpClient client, int status, String body) throws Exception {
        // 指定された状態コードと本文を返すHttpResponseモックを登録します。
        HttpResponse<String> response = mock(HttpResponse.class);
        when(client.send(any(HttpRequest.class), ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
                .thenReturn(response);
        when(response.statusCode()).thenReturn(status);
        when(response.body()).thenReturn(body);
        responses.put(client, response);
        return response;
    }

    private HttpResponse<String> lastResponse(HttpClient client) {
        // テスト用クライアントが返す応答モックを取得します。
        return responses.get(client);
    }

    private String team(long id, String name, int leagueId, int divisionId, String season, String active) {
        // 必要項目を持つ固定球団JSONを組み立てます。
        return "{\"id\":" + id + ",\"name\":\"" + name + "\",\"teamName\":\"Club\","
                + "\"shortName\":\"Short\",\"abbreviation\":\"TST\","
                + "\"league\":{\"id\":" + leagueId + ",\"name\":\"League\"},"
                + "\"division\":{\"id\":" + divisionId + ",\"name\":\"Division\"},"
                + "\"venue\":{\"name\":\"Ballpark\"},\"locationName\":\"City\","
                + "\"season\":" + season + ",\"active\":" + active + "}";
    }
}
