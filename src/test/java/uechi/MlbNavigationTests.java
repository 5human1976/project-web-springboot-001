package uechi;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * 【ソースファイル名】
 * MlbNavigationTests.java
 *
 * 【概要】
 * ControllerとThymeleafを通してMLB画面間のパラメータと戻り先を確認するクラスです。
 * ポストシーズン連携と既存の通常試合・順位表の画面遷移の回帰確認に使用します。
 *
 * 【作成日】2026-11-30
 * 【最終更新日】2026-11-30
 *
 * @author masa
 * @version 1.0
 */
@WebMvcTest(MlbController.class)
class MlbNavigationTests {
    @Autowired
    private MockMvc mvc;
    @MockitoBean
    private MlbGameService games;
    @MockitoBean
    private MlbPlayerService players;
    @MockitoBean
    private MlbTeamService teams;
    @MockitoBean
    private MlbStandingsService standings;
    @MockitoBean
    private MlbPostseasonService postseason;

    @BeforeEach
    void prepareGamesAndRoster() {
        // 両チームの全選手区分にデータを用意し、すべての詳細リンクを描画します。
        var batter = new MlbBatter(10, 1, "Batter", false, 0, 4, 1, 0, 0, 0);
        var pitcher = new MlbPitcher(20, "Pitcher", "1.0", 0, 0, 0, 0, 1);
        var lineup = new MlbTeamPlayers(List.of(batter), List.of(batter), pitcher,
                List.of(pitcher), pitcher);
        when(games.getGameDetail(813024)).thenReturn(new MlbGameDetail(813024,
                "2025-10-01 10:00", 113L, "Away", 1, 119L, "Home", 2, "Final", "Park",
                List.of(new MlbInningScore(1, 1, 2)), 1, 0, 2, 0, "W", "L", "S", lineup, lineup));
        when(teams.getTeamRoster(anyLong(), anyInt()))
                .thenReturn(List.of(new MlbTeamRosterPlayer(10L, "Batter", "1", "OF")));

        // 一覧の試合IDから実際の詳細リンクを生成するためのシリーズを用意します。
        var game = new MlbPostseasonGame(813024, 1, "2025-10-01T01:00:00Z",
                "2025-10-01 10:00", "Final", 113L, "Away", 1, 119L, "Home", 2);
        when(postseason.getPostseasonSeries(2025)).thenReturn(List.of(new MlbPostseasonSeries(
                2025, "series", "W", "WS", "World Series", 113L, "Away", 119L, "Home", List.of(game))));
    }

    @Test
    void postseasonListLinksToGameWithDisplayedSeason() throws Exception {
        // 描画された一覧リンクをたどり、年度と遷移元がModelに保持されることを確認します。
        String link = links(html(page("/mlb/postseason")), "/mlb/game/").getFirst();
        assertEquals("/mlb/game/813024?from=postseason&postseasonSeason=2025", link);
        var detail = page(link);
        assertEquals(2025, detail.getModelAndView().getModel().get("postseasonSeason"));
        assertEquals("postseason", detail.getModelAndView().getModel().get("from"));
        assertOnlyReturn(html(detail), "← ポストシーズン一覧へ戻る", "/mlb/postseason");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void postseasonDisplaysConfirmedCountsAndOnlyConfirmedWinner(boolean uncertain) throws Exception {
        // 集計結果を描画し、不明がある場合は確認済み勝数と未確定を明示することを確認します。
        var result = new MlbPostseasonSeries(2025, "W_1", "W", "WS", "World Series",
                119L, "Los Angeles Dodgers", 141L, "Toronto Blue Jays", List.of(),
                4, 3, uncertain ? null : 119L, uncertain ? null : "Los Angeles Dodgers", uncertain);
        when(postseason.getPostseasonSeries(2025)).thenReturn(List.of(result));
        String rendered = html(page("/mlb/postseason"));
        assertTrue(rendered.contains("Los Angeles Dodgers</span>"));
        assertTrue(rendered.contains("4勝</span>"));
        assertTrue(rendered.contains("Toronto Blue Jays</span>"));
        assertTrue(rendered.contains("3勝</span>"));
        assertTrue(rendered.contains("シリーズ勝者：<span>" + (uncertain ? "未確定" : "Los Angeles Dodgers") + "</span>"));
        assertEquals(uncertain, rendered.contains("確認済みの勝数です。"));
    }

    @Test
    void allHomeAndAwayLinksCarryNavigation() throws Exception {
        // Home・Awayのチーム6リンクと野手・投手10リンクの引き継ぎを確認します。
        String detail = html(page(postseasonGame() + "&targetDate=2025-10-01"));
        var teamLinks = links(detail, "/mlb/team/");
        var playerLinks = links(detail, "/mlb/player/");
        assertEquals(6, teamLinks.size());
        assertEquals(10, playerLinks.size());
        for (String link : java.util.stream.Stream.concat(teamLinks.stream(), playerLinks.stream()).toList()) {
            assertNavigation(link);
            assertTrue(link.contains("targetDate=2025-10-01"));
            var model = page(link).getModelAndView().getModel();
            assertEquals("postseason", model.get("from"));
            assertEquals(2025, model.get("postseasonSeason"));
            assertEquals(813024L, model.get("gamePk"));
        }
    }

    @Test
    void teamRosterYearAndPlayerRoundTripKeepPostseasonYear() throws Exception {
        // ロスターを2024年に変更しても、元の2025年ポストシーズンまで戻れることを確認します。
        String teamUrl = links(html(page(postseasonGame() + "&targetDate=2025-10-01")), "/mlb/team/").getFirst();
        String team = html(page(teamUrl + "&season=2024"));
        for (String[] field : new String[][] {{"from", "postseason"}, {"postseasonSeason", "2025"},
                {"gamePk", "813024"}, {"targetDate", "2025-10-01"}}) {
            assertTrue(team.contains("name=\"" + field[0] + "\" value=\"" + field[1] + "\""));
        }
        verify(teams).getTeamRoster(113, 2024);
        String playerLink = links(team, "/mlb/player/").getFirst();
        assertNavigation(playerLink);
        assertTrue(playerLink.contains("season=2024"));
        String player = html(page(playerLink));
        String backToTeam = links(player, "/mlb/team/").getFirst();
        assertOnlyReturn(player, "← チーム詳細へ戻る", backToTeam);
        assertNavigation(backToTeam);
        assertTrue(backToTeam.contains("season=2024"));
        String backToGame = links(html(page(backToTeam)), "/mlb/game/").getFirst();
        assertNavigation(backToGame);
        assertOnlyReturn(html(page(backToGame)), "← ポストシーズン一覧へ戻る", "/mlb/postseason");
    }

    @Test
    void playerReturnsDirectlyToPostseasonGame() throws Exception {
        // 試合から直接開いた選手は、日付とポストシーズン情報を保持して試合へ戻します。
        String playerUrl = links(html(page(postseasonGame() + "&targetDate=2025-10-01")), "/mlb/player/").getFirst();
        String player = html(page(playerUrl));
        String back = links(player, "/mlb/game/").getFirst();
        assertNavigation(back);
        assertTrue(back.contains("targetDate=2025-10-01"));
        assertOnlyReturn(player, "← 試合詳細へ戻る", back);
        assertOnlyReturn(html(page(back)), "← ポストシーズン一覧へ戻る", "/mlb/postseason");
    }

    @Test
    void regularGamePlayerAndTeamKeepOriginalDate() throws Exception {
        // 通常試合から選手・チームを往復しても、元の日付の試合一覧へ戻すことを確認します。
        String detail = html(page("/mlb/game/813024?targetDate=2025-10-01"));
        for (String prefix : List.of("/mlb/player/", "/mlb/team/")) {
            String destination = links(detail, prefix).getFirst();
            String back = links(html(page(destination)), "/mlb/game/").getFirst();
            assertOnlyReturn(html(page(back)), "← 試合一覧へ戻る", "/mlb?targetDate=2025-10-01");
        }
        assertOnlyReturn(html(page("/mlb/game/813024")), "← 試合一覧へ戻る", "/mlb");
    }

    @Test
    void standingsTeamPlayerRoundTripPreservesStandingsPriority() throws Exception {
        // 順位表からの経路では試合IDやポストシーズン年度があっても順位表を優先します。
        String teamUrl = "/mlb/team/119?season=2025&from=standings&gamePk=813024&postseasonSeason=2025";
        String team = html(page(teamUrl));
        assertTrue(team.contains("name=\"from\" value=\"standings\""));
        String player = html(page(links(team, "/mlb/player/").getFirst()));
        String back = links(player, "/mlb/team/").getFirst();
        assertOnlyReturn(player, "← チーム詳細へ戻る", back);
        assertOnlyReturn(html(page(back)), "← 順位表へ戻る", "/mlb/standings?season=2025");
    }

    @ParameterizedTest
    @ValueSource(strings = {"2024", "2026", "0", "-1", "abc", "2147483648", ""})
    void invalidPostseasonYearFallsBackOnEveryDetailPage(String year) throws Exception {
        // 不正な年度を補完せず、選手・チームを経由した場合も日付指定一覧へ戻します。
        for (String path : List.of("/mlb/game/813024", "/mlb/player/10", "/mlb/team/119")) {
            String query = "?from=postseason&postseasonSeason=" + year + "&targetDate=2025-10-01";
            if (!path.contains("/game/")) {
                query += "&gamePk=813024";
            }
            var result = page(path + query);
            assertNull(result.getModelAndView().getModel().get("postseasonSeason"));
            assertEquals(false, result.getModelAndView().getModel().get("postseasonReturn"));
            String detail = html(result);
            if (!path.contains("/game/")) {
                detail = html(page(links(detail, "/mlb/game/").getFirst()));
            }
            assertOnlyReturn(detail, "← 試合一覧へ戻る", "/mlb?targetDate=2025-10-01");
        }
    }

    @Test
    void missingYearOrDifferentOriginCannotSelectPostseasonReturn() throws Exception {
        // 年度未指定や別の遷移元ではポストシーズンの戻るリンクを表示しないことを確認します。
        for (String query : List.of("from=postseason", "postseasonSeason=2025", "from=other&postseasonSeason=2025")) {
            assertOnlyReturn(html(page("/mlb/game/813024?" + query)), "← 試合一覧へ戻る", "/mlb");
        }
    }

    @Test
    void apiFailuresKeepNavigationOnAllDetailPages() throws Exception {
        // 各APIを失敗させても、エラー画面に戻るための情報と単一の戻るリンクを保持します。
        when(games.getGameDetail(anyLong())).thenThrow(new IllegalStateException());
        when(players.getPlayerProfile(anyLong())).thenThrow(new IllegalStateException());
        when(players.getPlayerHittingYearByYear(anyLong())).thenThrow(new IllegalStateException());
        when(players.getPlayerPitchingYearByYear(anyLong())).thenThrow(new IllegalStateException());
        when(teams.getTeamProfile(anyLong())).thenThrow(new IllegalStateException());
        when(teams.getTeamRoster(anyLong(), anyInt())).thenThrow(new IllegalStateException());
        assertOnlyReturn(html(page(postseasonGame())), "← ポストシーズン一覧へ戻る", "/mlb/postseason");
        for (String path : List.of("/mlb/player/10", "/mlb/team/119")) {
            var result = page(path + "?from=postseason&postseasonSeason=2025&gamePk=813024&season=2024&targetDate=2025-10-01");
            var model = result.getModelAndView().getModel();
            assertEquals(2025, model.get("postseasonSeason"));
            assertEquals("postseason", model.get("from"));
            assertNotNull(model.get("errorMessage"));
            String back = links(html(result), "/mlb/game/").getFirst();
            assertNavigation(back);
            assertOnlyReturn(html(result), "← 試合詳細へ戻る", back);
        }
        String player = html(page("/mlb/player/10?teamId=119&season=2024&from=postseason&postseasonSeason=2025&gamePk=813024"));
        String back = links(player, "/mlb/team/").getFirst();
        assertNavigation(back);
        assertTrue(back.contains("season=2024"));
        assertOnlyReturn(player, "← チーム詳細へ戻る", back);
    }

    private String postseasonGame() {
        // 共通のポストシーズン試合URLを返します。
        return "/mlb/game/813024?from=postseason&postseasonSeason=2025";
    }

    private MvcResult page(String url) throws Exception {
        // 実際のSpring MVCとThymeleafで要求を処理し、正常なHTML応答を取得します。
        return mvc.perform(get(url)).andExpect(status().isOk()).andReturn();
    }

    private String html(MvcResult result) throws Exception {
        // 日本語の表示と生成URLを確認できるよう、HTMLをUTF-8で読み取ります。
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private List<String> links(String html, String prefix) {
        // 描画済みのリンクから指定パスを抽出し、クエリのHTMLエスケープを戻します。
        return Pattern.compile("href=\"([^\"]*)\"").matcher(html).results()
                .map(match -> match.group(1).replace("&amp;", "&"))
                .filter(link -> link.startsWith(prefix)).toList();
    }

    private void assertNavigation(String url) {
        // 試合IDとポストシーズンの年度・遷移元がURL内に保持されることを確認します。
        assertTrue(url.contains("813024"), url);
        assertTrue(url.contains("from=postseason"), url);
        assertTrue(url.contains("postseasonSeason=2025"), url);
    }

    private void assertOnlyReturn(String html, String label, String url) {
        // 指定した戻るリンクだけが1つ表示され、競合する戻り先がないことを確認します。
        var returns = Pattern.compile("<a[^>]*href=\"([^\"]*)\"[^>]*>(← [^<]*戻る)</a>")
                .matcher(html).results().toList();
        assertEquals(1, returns.size(), html);
        assertEquals(label, returns.getFirst().group(2));
        assertEquals(url, returns.getFirst().group(1).replace("&amp;", "&"));
    }
}
