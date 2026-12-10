package uechi;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneId;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.ui.ExtendedModelMap;

import tools.jackson.databind.json.JsonMapper;

/**
 * 【ソースファイル名】
 * MlbPlayerServiceTests.java
 *
 * 【概要】
 * 選手Serviceの年齢・単位変換と独立したエラー処理を確認するクラスです。
 *
 * 【作成日】2026-11-28
 * 【最終更新日】2026-12-07
 *
 * @author masa
 * @version 1.0
 */
class MlbPlayerServiceTests {
    @Test
    void parsesProfileAndActualSplitShapes() throws Exception {
        // 実APIと同じ構造の固定JSONを返し、HTTP通信を増やさず球団情報を取得します。
        var service = serviceReturning("""
                {"people":[{"id":10,"fullName":"Sample","primaryNumber":"00","currentTeam":{"id":999,"name":"Unknown club"}}],
                 "stats":[{"splits":[
                   {"season":"2025","sport":{"id":1},"gameType":"R","team":{"id":108,"name":"Angels"},"stat":{"homeRuns":0,"inningsPitched":"6.2"}},
                   {"season":"2025","sport":{"id":1},"gameType":"R","team":{"id":119,"name":"Dodgers"},"stat":{"homeRuns":1}},
                   {"season":"2025","sport":{"id":1},"gameType":"R","numTeams":2,"stat":{"homeRuns":1}},
                   {"season":"2024","sport":{"id":11},"gameType":"R","team":{"id":"120","name":"Minor club"},"stat":{}},
                   {"season":"2023","sport":{"id":1},"gameType":"R","team":{"id":9223372036854775808},"stat":{}},
                   {"season":"unknown","sport":{"id":1},"gameType":"R","stat":{}}
                 ]}]}
                """);
        var profile = service.getPlayerProfile(10);
        assertEquals(999L, profile.getCurrentTeamId());
        assertEquals("00", profile.getPrimaryNumber());
        assertEquals("Unknown club", profile.getCurrentTeam());
        var hitting = service.getPlayerHittingYearByYear(10);
        assertEquals(List.of("2023", "2024", "2025", "2025", "2025", "unknown"),
                hitting.stream().map(MlbPlayerHittingSeason::getSeason).toList());
        assertNull(hitting.get(0).getTeamId());
        assertEquals("-", hitting.get(0).getTeamName());
        assertNull(hitting.get(1).getTeamId());
        assertFalse(hitting.get(1).isMlb());
        assertEquals(108L, hitting.get(2).getTeamId());
        assertEquals("Angels", hitting.get(2).getTeamName());
        assertEquals(0, hitting.get(2).getHomeRuns());
        assertTrue(hitting.get(4).isSeasonTotal());
        assertFalse(hitting.getLast().isSeasonTotal());
        var pitching = service.getPlayerPitchingYearByYear(10);
        assertEquals("6.2", pitching.get(2).getInningsPitched());
        assertEquals(108L, pitching.get(2).getTeamId());
        assertEquals("Angels", pitching.get(2).getTeamName());
        assertTrue(pitching.get(4).isSeasonTotal());
    }

    @Test
    void doesNotInferCurrentTeamFromMissingOrInvalidId() throws Exception {
        // 現在所属が未設定、文字列、0の場合にIDを補完しないことを確認します。
        for (String team : List.of("null", "{\"id\":\"119\"}", "{\"id\":0}")) {
            var service = serviceReturning("{\"people\":[{\"id\":10,\"currentTeam\":" + team + "}]}");
            assertNull(service.getPlayerProfile(10).getCurrentTeamId());
            assertEquals("-", service.getPlayerProfile(10).getCurrentTeam());
        }
    }

    @SuppressWarnings("unchecked")
    private MlbPlayerService serviceReturning(String json) throws Exception {
        // HTTPクライアントを固定レスポンスへ差し替えて実際のJSON解析を通します。
        var client = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn(json);
        when(client.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(response);
        return new MlbPlayerService(client, new JsonMapper());
    }
    @Test
    void preservesAgeAndUnitConversions() {
        // 日本時間の当日を基準に、誕生日前後と不正な日付の処理を確認します。
        var service = new MlbPlayerService(mock(HttpClient.class), new JsonMapper());
        var today = LocalDate.now(ZoneId.of("Asia/Tokyo"));
        assertEquals(Integer.valueOf(Period.between(LocalDate.of(1994, 7, 5), today).getYears()),
                ReflectionTestUtils.<Integer>invokeMethod(service, "calculateAge", "1994-07-05"));
        assertEquals(Integer.valueOf(20),
                ReflectionTestUtils.<Integer>invokeMethod(service, "calculateAge", today.minusYears(20).toString()));
        assertNull(ReflectionTestUtils.invokeMethod(service, "calculateAge", today.plusDays(1).toString()));
        assertNull(ReflectionTestUtils.invokeMethod(service, "calculateAge", "2025-02-30"));

        // 身長と体重の四捨五入、不正形式と欠損値を確認します。
        assertEquals(Integer.valueOf(193),
                ReflectionTestUtils.<Integer>invokeMethod(service, "convertHeightToCm", "6' 4\""));
        assertEquals(Integer.valueOf(95),
                ReflectionTestUtils.<Integer>invokeMethod(service, "convertWeightToKg", 210));
        assertNull(ReflectionTestUtils.invokeMethod(service, "convertHeightToCm", "6' 12\""));
        assertNull(ReflectionTestUtils.invokeMethod(service, "convertHeightToCm", "-"));
        assertNull(ReflectionTestUtils.invokeMethod(service, "convertWeightToKg", (Object) null));
        assertNull(ReflectionTestUtils.invokeMethod(service, "parseSeasonYear", "unknown"));
    }

    @Test
    void keepsIndependentErrorsAndNavigation() {
        // 各APIだけを順に失敗させ、残りの取得処理と戻り先情報が維持されることを確認します。
        for (int failed = 0; failed < 3; failed++) {
            var api = mock(MlbGameService.class);
            var standings = mock(MlbStandingsService.class);
            var team = mock(MlbTeamService.class);
            var player = mock(MlbPlayerService.class);
            var profile = mock(MlbPlayerProfile.class);
            when(player.getPlayerProfile(660271)).thenReturn(profile);
            when(player.getPlayerHittingYearByYear(660271)).thenReturn(List.of());
            when(player.getPlayerPitchingYearByYear(660271)).thenReturn(List.of());
            if (failed == 0) {
                when(player.getPlayerProfile(660271)).thenThrow(new IllegalStateException());
            } else if (failed == 1) {
                when(player.getPlayerHittingYearByYear(660271)).thenThrow(new IllegalStateException());
            } else {
                when(player.getPlayerPitchingYearByYear(660271)).thenThrow(new IllegalStateException());
            }
            var model = new ExtendedModelMap();
            var controller = new MlbController(api, standings, team, player, mock(MlbPostseasonService.class),
                    mock(uechi.assets.MlbAssetModelAssembler.class));
            assertEquals("mlb-player", controller.player(660271, 119L, 2025, "standings", null, null, null,
                    824474L, LocalDate.of(2026, 8, 21), model));
            assertEquals(failed == 0, model.containsAttribute("errorMessage"));
            assertEquals(failed == 1, model.containsAttribute("hittingErrorMessage"));
            assertEquals(failed == 2, model.containsAttribute("pitchingErrorMessage"));
            assertEquals(failed != 0, model.containsAttribute("playerProfile"));
            assertEquals(failed != 1, model.containsAttribute("hittingSeasons"));
            assertEquals(failed != 2, model.containsAttribute("pitchingSeasons"));
            assertEquals(119L, model.get("teamId"));
            assertEquals(2025, model.get("season"));
            assertEquals("standings", model.get("from"));
            assertEquals(824474L, model.get("gamePk"));
            assertEquals(LocalDate.of(2026, 8, 21), model.get("targetDate"));
            verify(player).getPlayerProfile(660271);
            verify(player).getPlayerHittingYearByYear(660271);
            verify(player).getPlayerPitchingYearByYear(660271);
            verifyNoInteractions(api, standings, team);
        }
    }
}
