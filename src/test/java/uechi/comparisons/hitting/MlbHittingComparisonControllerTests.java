package uechi.comparisons.hitting;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;
import uechi.*;
import uechi.assets.MlbAssetModelAssembler;
import uechi.rankings.hitting.*;
import uechi.rankings.hitting.MlbHittingSeasonData.GameType;
import uechi.rankings.hitting.MlbHittingRankingCache.*;

/**
 * 【ソースファイル名】
 * MlbHittingComparisonControllerTests.java
 *
 * 【概要】
 * 野手比較の入力検証と年度ごとの画面表示を外部通信なしで検証します。
 *
 * 【作成日】2026-12-21
 * 【最終更新日】2026-12-22
 *
 * @author masa
 * @version 1.0
 */
@WebMvcTest({MlbHittingComparisonController.class, MlbController.class})
@Import({MlbHittingComparisonService.class, MlbHittingRadarService.class, MlbHittingHistoryCache.class})
class MlbHittingComparisonControllerTests {
    private static final String URL = "/mlb/comparisons/hitting";
    @Autowired MockMvc mvc;
    @Autowired JsonMapper json;
    @MockitoBean MlbHittingRankingService rankings;
    @MockitoBean MlbHittingHistoryService history;
    @MockitoBean MlbAssetModelAssembler assets;
    @MockitoBean MlbGameService games;
    @MockitoBean MlbPlayerService profiles;
    @MockitoBean MlbPostseasonService playoffs;
    @MockitoBean MlbStandingsService standings;
    @MockitoBean MlbTeamService teams;

    @ParameterizedTest
    @ValueSource(strings = {"seasonA=1999", "seasonB=9999", "gameType=X", "playerA=0", "playerB=-1",
            "playerA=9223372036854775808", "playerA=1&playerB=1", "season=2024", "gameType=R&gameType=P"})
    void invalid(String query) throws Exception {
        // 不正条件をデータ取得前に拒否します。
        mvc.perform(get(URL + "?" + query)).andExpect(status().isBadRequest());
        verifyNoInteractions(rankings, history);
    }

    private Result data(int year, GameType type) {
        // 同じIDの本塁打数を年ごとに変えて表とグラフの対応を検証します。
        var stats = MlbHittingStats.parse(json.createObjectNode().put("homeRuns", year - 2024)
                .put("plateAppearances", 10).put("baseOnBalls", 1).put("strikeOuts", 2));
        var item = new MlbHittingRankingItem(7, "Test <Player>", "選手", 30, "TWP", "L", null,
                List.of(new MlbHittingTeamMembership(119, "Team " + year, "LAD", 104, 203, true)), true, stats);
        return new Result(State.FRESH, new MlbHittingSeasonData(new MlbHittingSeasonData.Key(year, type),
                Instant.EPOCH, 2026, List.of(item), Map.of(), List.of()), Set.of(7L), null);
    }

    @Test
    void selection() throws Exception {
        // 選択前の候補とメニューを確認します。
        when(rankings.loadForComparison(anyInt(), eq(GameType.R), eq(false), anyLong())).thenReturn(data(2025, GameType.R));
        String html = mvc.perform(get(URL)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertTrue(html.contains("野手選手比較") && html.contains("Test &lt;Player&gt;"));
        assertFalse(html.contains("chart.umd.min.js"));
        verifyNoInteractions(history);
    }

    @Test
    void differentYears() throws Exception {
        // 同一選手の異年度比較で履歴1系列と表24行を確認します。
        when(rankings.loadForComparison(anyInt(), eq(GameType.P), eq(true), anyLong())).thenAnswer(i -> data(i.getArgument(0), GameType.P));
        when(history.fetch(eq(7L), eq(GameType.P), any())).thenReturn(
                new MlbHittingHistoryService.History(Map.of(), Instant.EPOCH, List.of()));
        var response = mvc.perform(get("/hub" + URL + "?seasonA=2024&seasonB=2025&gameType=P&playerA=7&playerB=7")
                .contextPath("/hub")).andExpect(status().isOk()).andReturn();
        String html = response.getResponse().getContentAsString();
        // 表示確認用に指定された場合だけ、架空の成績を使った画面を保存します。
        if (Boolean.getBoolean("comparison.preview")) {
            java.nio.file.Files.writeString(java.nio.file.Path.of("target/comparison-preview.html"), html);
        }
        assertTrue(html.contains("/hub/vendor/chart.js/4.6.3/chart.umd.min.js"));
        assertTrue(html.contains("Team 2024") && html.contains("Team 2025") && html.contains("id=\"radar\""));
        assertEquals(24, html.split("scope=\"row\"").length - 1);
        var chart = json.readTree((String) response.getModelAndView().getModel().get("chart"));
        assertEquals(1, chart.path("lines").path("HR").size());
        assertEquals(8, chart.path("bars").size());
        assertEquals("[0,1]", chart.path("bars").path("HR").toString());
        verify(history).fetch(eq(7L), eq(GameType.P), any());
    }

    private String page(String url) throws Exception {
        // コンテキストパス付きの画面を取得します。
        return mvc.perform(get(java.net.URI.create(url)).contextPath("/hub")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    @Test
    @org.springframework.test.annotation.DirtiesContext
    void comparisonRoundTrip() throws Exception {
        // 同一選手の両年度で生成したリンクから詳細を経由し、元の比較表を復元します。
        when(rankings.loadForComparison(anyInt(), eq(GameType.P), eq(true), anyLong())).thenAnswer(i -> data(i.getArgument(0), GameType.P));
        when(history.fetch(eq(7L), eq(GameType.P), any())).thenReturn(
                new MlbHittingHistoryService.History(Map.of(), Instant.EPOCH, List.of()));
        when(profiles.getPlayerProfile(7)).thenReturn(new MlbPlayerProfile(7, "Test", "17", "Dodgers",
                "TWP", "L", "R", "-", 30, "-", 193, 95, "-", 119L));
        String original = "/hub" + URL + "?seasonA=2024&seasonB=2025&gameType=P&playerA=7&playerB=7";
        var links = java.util.regex.Pattern.compile("href=\"(/hub/mlb/player/7\\?[^\"]+)\"")
                .matcher(page(original)).results().map(m -> m.group(1).replace("&amp;", "&")).toList();
        assertEquals(2, links.size());
        assertEquals(links.getFirst(), links.getLast());
        String detail = page(links.getFirst());
        assertTrue(detail.contains("class=\"app-nav-link is-active\" href=\"/hub" + URL + "\""));
        assertTrue(detail.contains("← 野手選手比較へ戻る"));
        assertFalse(detail.contains("試合一覧へ戻る"));
        String back = java.util.regex.Pattern.compile("href=\"(/hub" + URL + "\\?[^\"]+)\"")
                .matcher(detail).results().findFirst().orElseThrow().group(1).replace("&amp;", "&");
        assertEquals(original, back);
        assertTrue(page(back).contains("詳細成績比較"));
    }

    @Test
    void detailFailureKeepsBothPlayers() throws Exception {
        // B側の選手を開いた場合も順序を保ち、取得失敗後の復帰先を確認します。
        when(profiles.getPlayerProfile(8)).thenThrow(new IllegalStateException());
        when(profiles.getPlayerHittingYearByYear(8)).thenThrow(new IllegalStateException());
        when(profiles.getPlayerPitchingYearByYear(8)).thenThrow(new IllegalStateException());
        String html = page("/hub/mlb/player/8?from=hittingComparison&cmpSeasonA=2025&cmpSeasonB=2025"
                + "&cmpGameType=R&cmpPlayerA=7&cmpPlayerB=8");
        assertTrue(html.contains("取得に失敗"));
        assertTrue(html.replace("&amp;", "&").contains("/hub" + URL
                + "?seasonA=2025&seasonB=2025&gameType=R&playerA=7&playerB=8"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "&cmpPlayerB=7", "&cmpPlayerB=0", "&cmpPlayerB=9223372036854775808",
            "&cmpPlayerB=8&from=players", "&cmpPlayerB=8&cmpSeasonA=2020", "&cmpPlayerB=8&teamId=119",
            "&cmpPlayerB=8&hitSeason=2024", "&cmpPlayerB=8&pitchSeason=2024", "&cmpPlayerB=8&listSeason=2024",
            "&cmpPlayerB=8&returnUrl=https://example.org", "&cmpPlayerB=8&gamePk=123"})
    void invalidReturnUsesInitialPage(String suffix) throws Exception {
        // 混在条件を破棄して比較画面への復帰リンクだけを残します。
        when(profiles.getPlayerProfile(7)).thenThrow(new IllegalStateException());
        String html = page("/hub/mlb/player/7?from=hittingComparison&cmpSeasonA=2025&cmpSeasonB=2025"
                + "&cmpGameType=R&cmpPlayerA=7" + suffix);
        assertTrue(html.contains("href=\"/hub" + URL + "\" class=\"app-button app-button-secondary\">← 野手選手比較へ戻る"));
        assertFalse(html.contains("example.org") || html.contains("チーム詳細へ戻る") || html.contains("試合詳細へ戻る"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"cmpGameType=X", "cmpSeasonA=1999", "cmpSeasonB=9999", "cmpPlayerA=9", "cmpPlayerA=+7"})
    void invalidValuesOrUnrelatedPlayer(String replacement) {
        // 詳細パスと無関係なIDや許可範囲外の値を拒否します。
        Map<String, String[]> params = new HashMap<>();
        for (String pair : ("from=hittingComparison&cmpSeasonA=2024&cmpSeasonB=2025&cmpGameType=R"
                + "&cmpPlayerA=7&cmpPlayerB=8&" + replacement).split("&")) {
            String[] parts = pair.split("=");
            params.put(parts[0], new String[] {parts[1]});
        }
        assertEquals(URL, MlbHittingComparisonNavigation.returnUrl(params, "7"));
    }
}
