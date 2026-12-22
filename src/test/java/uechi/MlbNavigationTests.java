package uechi;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Pattern;

import uechi.assets.AssetReference;
import uechi.assets.MlbAssetModelAssembler;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
 * 【最終更新日】2026-12-22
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
    @MockitoBean
    private MlbAssetModelAssembler assetAssembler;

    @BeforeEach
    void prepareGamesAndRoster() {
        // 画像未登録時の共通ヘッダー表示を既定状態として用意します。
        when(assetAssembler.mlbLogo()).thenReturn(new AssetReference(null, "", false));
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
        when(teams.getTeamProfile(119)).thenReturn(new MlbTeamProfile(119, "Dodgers", "LAD", "NL", "West", "Park"));

        // 一覧の試合IDから実際の詳細リンクを生成するためのシリーズを用意します。
        var game = new MlbPostseasonGame(813024, 1, "2025-10-01T01:00:00Z",
                "2025-10-01 10:00", "Final", 113L, "Away", 1, 119L, "Home", 2);
        for (int year : MlbPostseasonRules.supportedSeasons()) {
            when(postseason.getPostseasonSeries(year)).thenReturn(List.of(new MlbPostseasonSeries(
                    year, "series", "W", "WS", "World Series", 113L, "Away", 119L, "Home", List.of(game))));
        }
    }

    @Test
    void leagueHeadingsUseOnlyAvailableLogos() throws Exception {
        // チーム一覧の見出しを表示し、3画面共通で両方・片方・未登録の状態を検証します。
        when(teams.getTeams()).thenReturn(List.of(new MlbTeamSummary(101L, "Club", "Club", "Club",
                "ABC", 103, "American League", 200, "West", "Park", "City", 2025, true)));
        String al = "/assets/images/leagues/103/logos/alternate/primary.png";
        String nl = "/assets/images/leagues/104/logos/primary/primary.png";
        for (int count = 0; count <= 2; count++) {
            // リーグごとの利用可否を設定し、コンテキストパス付きで各画面を描画します。
            when(assetAssembler.leagueLogo(103)).thenReturn(new AssetReference(al, "", count >= 1));
            when(assetAssembler.leagueLogo(104)).thenReturn(new AssetReference(nl, "", count == 2));
            for (String page : List.of("teams", "standings", "postseason")) {
                String rendered = html(mvc.perform(get("/portal/mlb/" + page).contextPath("/portal"))
                        .andExpect(status().isOk()).andReturn());

                // リーグ名を維持し、利用可能な画像だけを各見出しに一度ずつ表示します。
                assertTrue(rendered.contains("AMERICAN LEAGUE"), page);
                assertTrue(rendered.contains("NATIONAL LEAGUE"), page);
                assertEquals(count, Pattern.compile("class=\"league-logo\"").matcher(rendered).results().count(), page);
                assertEquals(count >= 1, rendered.contains("src=\"/portal" + al + "\""), page);
                assertEquals(count == 2, rendered.contains("src=\"/portal" + nl + "\""), page);
            }
        }
    }

    @Test
    void standingsReusesTeamLogoAcrossDuplicateIds() throws Exception {
        // 同じ球団IDが複数地区に現れる場合と未登録球団の混在を再現します。
        var team = new MlbStandingTeam(119, "Dodgers", 1, 90, 72, ".556", "-");
        var other = new MlbStandingTeam(120, "Other Club", 2, 80, 82, ".494", "10");
        when(standings.getStandings(2025)).thenReturn(List.of(
                new MlbStandingDivision(103, 200, "West", List.of(team, other)),
                new MlbStandingDivision(104, 203, "West", List.of(team))));
        String url = "/assets/images/teams/119/logos/alt/primary.png";
        when(assetAssembler.teamLogo(119)).thenReturn(new AssetReference(url, "", true));
        when(assetAssembler.teamLogo(120)).thenReturn(new AssetReference(null, "", false));

        // 画像を2か所に描画しても参照は各球団1回で、両球団の年度付きリンクが残ることを確認します。
        String rendered = html(mvc.perform(get("/portal/mlb/standings").contextPath("/portal"))
                .andExpect(status().isOk()).andReturn());
        verify(assetAssembler).teamLogo(119);
        verify(assetAssembler).teamLogo(120);
        assertEquals(2, Pattern.compile(Pattern.quote("src=\"/portal" + url + "\"")).matcher(rendered).results().count());
        assertTrue(rendered.contains(">Dodgers</a>"));
        assertTrue(rendered.contains(">Other Club</a>"));
        assertTrue(rendered.contains("/portal/mlb/team/119?season=2025&amp;from=standings"));
        assertTrue(rendered.contains("/portal/mlb/team/120?season=2025&amp;from=standings"));
    }

    @Test
    void detailsResolveOnlyTheDisplayedTeamLogo() throws Exception {
        // 詳細画面は対象球団だけを参照し、ロゴと名称を表示します。
        String url = "/assets/images/teams/119/logos/alt/primary.png";
        when(assetAssembler.teamLogo(119)).thenReturn(new AssetReference(url, "", true));
        String rendered = html(mvc.perform(get("/portal/mlb/team/119").contextPath("/portal"))
                .andExpect(status().isOk()).andReturn());
        assertTrue(rendered.contains("class=\"team-logo team-logo-detail\""));
        assertTrue(rendered.contains("src=\"/portal" + url + "\" alt=\"\""));
        assertTrue(rendered.contains("<h2>Dodgers</h2>"));
        verify(assetAssembler).teamLogo(119);

        // 基本情報が取得できない場合は画像を参照せず、既存のエラーを表示します。
        when(teams.getTeamProfile(119)).thenThrow(new IllegalStateException());
        String error = html(page("/mlb/team/119"));
        assertTrue(error.contains("チーム基本情報の取得に失敗しました。"));
        assertFalse(error.contains("team-logo-detail"));
        verify(assetAssembler, times(1)).teamLogo(anyLong());
    }

    @Test
    void sharedHeaderKeepsBrandAndOmitsUnavailableLogo() throws Exception {
        // ロゴを利用できない状態でもブランド名を表示し、空の画像要素を出力しないことを確認します。
        String rendered = html(page("/mlb/postseason"));
        assertTrue(rendered.contains("MLB DATA HUB"));
        assertFalse(rendered.contains("app-brand-logo"));
    }

    @Test
    void sharedHeaderUsesContextAwareLogoUrlWhenAvailable() throws Exception {
        // 利用可能なロゴを設定し、Thymeleafがコンテキストパス付きURLを生成することを確認します。
        when(assetAssembler.mlbLogo()).thenReturn(new AssetReference("/assets/images/mlb/logos/primary/primary.png", "", true));
        MvcResult result = mvc.perform(get("/portal/mlb/postseason").contextPath("/portal"))
                .andExpect(status().isOk()).andReturn();
        String rendered = html(result);
        assertTrue(rendered.contains("src=\"/portal/assets/images/mlb/logos/primary/primary.png\""));
        assertTrue(rendered.contains("alt=\"\""));
        assertTrue(rendered.contains("MLB DATA HUB"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/mlb?targetDate=2025-10-01", "/mlb/game/813024", "/mlb/player/10?from=game&gamePk=813024",
            "/mlb/teams", "/mlb/team/119", "/mlb/standings?season=2025", "/mlb/postseason"})
    void commonLogoAndFooterAreAvailableOnAllScreens(String url) throws Exception {
        // 共通ヘッダーを使う7画面すべてにロゴModel属性を提供することを確認します。
        MvcResult result = page(url);
        assertNotNull(result.getModelAndView().getModel().get("mlbLogo"));

        // 7画面の本文末尾に共通フッターが一度だけ表示され、利用区分と出典リンクが正しいことを確認します。
        String rendered = html(result);
        assertEquals(1, Pattern.compile("<footer\\b").matcher(rendered).results().count());
        assertTrue(rendered.matches("(?s).*<main\\b.*<footer class=\"app-footer\">.*</footer>\\s*</main>.*"));
        String footer = rendered.substring(rendered.indexOf("<footer"), rendered.indexOf("</footer>"));
        assertTrue(footer.contains("MLB DATA HUB | 非公式・個人利用システム"));
        assertTrue(footer.contains("Image courtesy of <a href=\"https://www.sportslogos.net/\" "
                + "target=\"_blank\" rel=\"noopener noreferrer\">SportsLogos.Net</a>"));
    }

    @Test
    void postseasonListLinksToGameWithDisplayedSeason() throws Exception {
        // 描画された一覧リンクをたどり、年度と遷移元がModelに保持されることを確認します。
        String link = links(html(page("/mlb/postseason")), "/mlb/game/").getFirst();
        assertEquals("/mlb/game/813024?from=postseason&postseasonSeason=2025", link);
        var detail = page(link);
        assertEquals(2025, detail.getModelAndView().getModel().get("postseasonSeason"));
        assertEquals("postseason", detail.getModelAndView().getModel().get("from"));
        assertOnlyReturn(html(detail), "← ポストシーズン一覧へ戻る", "/mlb/postseason?season=2025");
    }

    @Test
    void missingSeasonDefaultsTo2025() throws Exception {
        // 年度未指定の場合だけ2025年を取得し、初期選択とフォームを表示することを確認します。
        var result = page("/mlb/postseason");
        assertEquals(2025, result.getModelAndView().getModel().get("season"));
        assertSeasonForm(html(result), 2025);
        verify(postseason).getPostseasonSeries(2025);
        verifyNoMoreInteractions(postseason);
    }

    @ParameterizedTest
    @ValueSource(ints = {2022, 2023, 2024, 2025, 2026})
    void selectedSeasonControlsServiceFormAndGameReturn(int year) throws Exception {
        // 全対応年度で選択肢・選択状態・詳細リンクと、元年度への戻りを確認します。
        var result = page("/mlb/postseason?season=" + year);
        assertEquals(year, result.getModelAndView().getModel().get("season"));
        assertEquals(MlbPostseasonRules.supportedSeasons(), result.getModelAndView().getModel().get("seasonOptions"));
        String rendered = html(result);
        assertSeasonForm(rendered, year);
        assertEquals(1, Pattern.compile("class=\"app-card postseason-series\"").matcher(rendered).results().count());
        assertEquals(7, Pattern.compile("<th scope=\"col\"").matcher(rendered).results().count());
        assertTrue(rendered.contains("class=\"app-table-scroll\" tabindex=\"0\" role=\"region\""));
        assertTrue(rendered.contains("aria-label=\"World Series：Away VS Homeの試合一覧\""));
        assertTrue(rendered.contains(year + "</span>年 ポストシーズン"));
        String detailLink = links(rendered, "/mlb/game/").getFirst();
        assertEquals(postseasonGame(year), detailLink);
        assertOnlyReturn(html(page(detailLink)), "← ポストシーズン一覧へ戻る", "/mlb/postseason?season=" + year);
        verify(postseason).getPostseasonSeries(year);
        verifyNoMoreInteractions(postseason);
    }

    @ParameterizedTest
    @ValueSource(strings = {"2021", "2027", "-1", "0", "abc", "2147483648", "", " ", " 2024 ", "<script>"})
    void invalidSeasonShowsReusableFormWithoutCallingService(String input) throws Exception {
        // 未対応年度・空文字・空白・不正値で通信せず、初期選択と入力エラーだけを表示します。
        var result = mvc.perform(get("/mlb/postseason").param("season", input))
                .andExpect(status().isOk()).andExpect(view().name("mlb-postseason"))
                .andExpect(model().attributeExists("errorMessage"))
                .andExpect(model().attributeDoesNotExist("series")).andReturn();
        assertEquals(2025, result.getModelAndView().getModel().get("season"));
        String rendered = html(result);
        assertSeasonForm(rendered, 2025);
        assertTrue(rendered.contains("対応している年度を選択してください。"));
        assertTrue(rendered.contains("<span>2025</span>年 ポストシーズン"));
        assertFalse(rendered.contains("class=\"app-card postseason-bracket\""));
        assertOnlyReturn(rendered, "← 試合一覧へ戻る", "/mlb");
        verifyNoInteractions(postseason, games, standings, players, teams);
    }

    @ParameterizedTest
    @ValueSource(ints = {2022, 2023, 2024, 2025, 2026})
    void postseasonApiFailureKeepsSelectedYearAndForm(int year) throws Exception {
        // 取得失敗時も検証済み年度とフォーム、通常試合一覧への戻るリンクを保持します。
        when(postseason.getPostseasonSeries(year)).thenThrow(new IllegalStateException());
        var result = page("/mlb/postseason?season=" + year);
        assertEquals(year, result.getModelAndView().getModel().get("season"));
        assertNotNull(result.getModelAndView().getModel().get("errorMessage"));
        String rendered = html(result);
        assertSeasonForm(rendered, year);
        assertTrue(rendered.contains("MLBポストシーズン情報の取得に失敗しました。"));
        assertFalse(rendered.contains("class=\"app-card postseason-bracket\""));
        assertFalse(rendered.contains("<table"));
        assertOnlyReturn(rendered, "← 試合一覧へ戻る", "/mlb");
        verify(postseason).getPostseasonSeries(year);
        verifyNoMoreInteractions(postseason);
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
        assertSeasonForm(rendered, 2025);
        assertEquals(1, Pattern.compile("class=\"app-card postseason-series\"").matcher(rendered).results().count());
        assertTrue(rendered.contains("このシリーズの試合情報がありません。"));
        assertFalse(rendered.contains("<table"));
        assertTrue(rendered.contains("Los Angeles Dodgers</span>"));
        assertTrue(rendered.contains("4勝</span>"));
        assertTrue(rendered.contains("Toronto Blue Jays</span>"));
        assertTrue(rendered.contains("3勝</span>"));
        assertTrue(rendered.contains("シリーズ勝者：<span>" + (uncertain ? "未確定" : "Los Angeles Dodgers") + "</span>"));
        assertEquals(uncertain, rendered.contains("確認済みの勝数です。"));
        assertEquals(uncertain, rendered.contains("勝者未確定<span>（確認済み勝数）</span>"));
        assertEquals(!uncertain, rendered.contains("postseason-match-team postseason-team-winner"));
        assertEquals(!uncertain, rendered.contains("WORLD SERIES CHAMPION</h2>"));
        assertEquals(uncertain, rendered.contains(">ワールドシリーズ優勝チーム</h2>"));
    }

    @Test
    void postseasonKeepsUnplacedSeriesAndEscapesUnknownGameStatus() throws Exception {
        // 分類不能なシリーズにも、取得できた試合と状態を表示します。
        var unknownGame = new MlbPostseasonGame(813024, 1, "2025-10-01T01:00:00Z",
                "2025-10-01 10:00", "<b>Other</b>", 113L, "Away", 0, 119L, "Home", null);
        var postponedGame = new MlbPostseasonGame(813025, 2, "2025-10-02T01:00:00Z",
                "2025-10-02 10:00", "Postponed", 113L, "Away", null, 119L, "Home", null);
        var unknown = new MlbPostseasonSeries(2025, "X_1", "X", "UNKNOWN", "Other",
                113L, "Away", 119L, "Home", List.of(unknownGame, postponedGame));
        when(postseason.getPostseasonSeries(2025)).thenReturn(List.of(unknown));
        String rendered = html(page("/mlb/postseason"));

        // 未配置の説明、スコアの0・欠損、状態のエスケープと既存詳細リンクを確認します。
        assertTrue(rendered.contains("トーナメント表に配置できないシリーズです。"));
        assertTrue(rendered.contains("分類不明</span>"));
        assertFalse(rendered.contains("class=\"postseason-bracket-grid\""));
        assertTrue(Pattern.compile("<span>0</span>\\s*−\\s*<span>-</span>").matcher(rendered).find());
        assertTrue(rendered.contains("<span class=\"app-status app-status-unknown\">&lt;b&gt;Other&lt;/b&gt;</span>"));
        assertFalse(rendered.contains("<b>Other</b>"));
        assertTrue(rendered.contains("<span class=\"app-status app-status-delayed\">延期</span>"));
        assertEquals(List.of(postseasonGame(2025), "/mlb/game/813025?from=postseason&postseasonSeason=2025"),
                links(rendered, "/mlb/game/"));
    }

    @ParameterizedTest
    @ValueSource(ints = {2022, 2023, 2024, 2025, 2026})
    void allHomeAndAwayLinksCarryNavigation(int year) throws Exception {
        // Home・Awayのチーム6リンクと野手・投手10リンクの引き継ぎを確認します。
        String detail = html(page(postseasonGame(year) + "&targetDate=2025-10-01"));
        var teamLinks = links(detail, "/mlb/team/");
        var playerLinks = links(detail, "/mlb/player/");
        assertEquals(6, teamLinks.size());
        assertEquals(10, playerLinks.size());
        for (String link : java.util.stream.Stream.concat(teamLinks.stream(), playerLinks.stream()).toList()) {
            assertNavigation(link, year);
            assertTrue(link.contains("targetDate=2025-10-01"));
            var model = page(link).getModelAndView().getModel();
            assertEquals("postseason", model.get("from"));
            assertEquals(year, model.get("postseasonSeason"));
            assertEquals(813024L, model.get("gamePk"));
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {2022, 2023, 2024, 2025, 2026})
    void teamRosterYearAndPlayerRoundTripKeepPostseasonYear(int year) throws Exception {
        // ロスターを別年度に変更しても、全対応年度の元のポストシーズンまで戻れることを確認します。
        int rosterSeason = year == 2024 ? 2023 : 2024;
        String teamUrl = links(html(page(postseasonGame(year) + "&targetDate=2025-10-01")), "/mlb/team/").getFirst();
        String team = html(page(teamUrl + "&season=" + rosterSeason));
        for (String[] field : new String[][] {{"from", "postseason"}, {"postseasonSeason", String.valueOf(year)},
                {"gamePk", "813024"}, {"targetDate", "2025-10-01"}}) {
            assertTrue(team.contains("name=\"" + field[0] + "\" value=\"" + field[1] + "\""));
        }
        verify(teams).getTeamRoster(113, rosterSeason);
        String playerLink = links(team, "/mlb/player/").getFirst();
        assertNavigation(playerLink, year);
        assertTrue(playerLink.contains("season=" + rosterSeason));
        String player = html(page(playerLink));
        String backToTeam = links(player, "/mlb/team/").getFirst();
        assertOnlyReturn(player, "← チーム詳細へ戻る", backToTeam);
        assertNavigation(backToTeam, year);
        assertTrue(backToTeam.contains("season=" + rosterSeason));
        String backToGame = links(html(page(backToTeam)), "/mlb/game/").getFirst();
        assertNavigation(backToGame, year);
        assertOnlyReturn(html(page(backToGame)), "← ポストシーズン一覧へ戻る", "/mlb/postseason?season=" + year);
    }

    @ParameterizedTest
    @ValueSource(ints = {2022, 2023, 2024, 2025, 2026})
    void playerReturnsDirectlyToPostseasonGame(int year) throws Exception {
        // 試合から直接開いた選手は、日付とポストシーズン情報を保持して試合へ戻します。
        String playerUrl = links(html(page(postseasonGame(year) + "&targetDate=2025-10-01")), "/mlb/player/").getFirst();
        String player = html(page(playerUrl));
        String back = links(player, "/mlb/game/").getFirst();
        assertNavigation(back, year);
        assertTrue(back.contains("targetDate=2025-10-01"));
        assertOnlyReturn(player, "← 試合詳細へ戻る", back);
        assertOnlyReturn(html(page(back)), "← ポストシーズン一覧へ戻る", "/mlb/postseason?season=" + year);
    }

    @Test
    void regularGamePlayerAndTeamKeepOriginalDate() throws Exception {
        // 通常試合から選手・チームを往復しても、元の日付の試合一覧へ戻すことを確認します。
        String detail = html(page("/mlb/game/813024?targetDate=2025-10-01"));
        for (String prefix : List.of("/mlb/player/", "/mlb/team/")) {
            String destination = links(detail, prefix).getFirst();
            String destinationHtml = html(page(destination));
            if (prefix.equals("/mlb/team/")) {
                // 対象日の年を初期年度に使い、ロスターから選手を経由しても対象日を保持します。
                assertTrue(destinationHtml.contains("value=\"2025\" step=\"1\" required"));
                String rosterPlayer = html(page(links(destinationHtml, "/mlb/player/").getFirst()));
                destinationHtml = html(page(links(rosterPlayer, "/mlb/team/").getFirst()));
            }
            String back = links(destinationHtml, "/mlb/game/").getFirst();
            assertOnlyReturn(html(page(back)), "← 試合一覧へ戻る", "/mlb?targetDate=2025-10-01");
        }
        assertOnlyReturn(html(page("/mlb/game/813024")), "← 試合一覧へ戻る", "/mlb");
    }

    @ParameterizedTest
    @ValueSource(ints = {2022, 2023, 2024, 2025, 2026})
    void standingsTeamPlayerRoundTripPreservesStandingsPriority(int year) throws Exception {
        // 順位表からの経路では試合IDやポストシーズン年度があっても順位表を優先します。
        String teamUrl = "/mlb/team/119?season=2025&from=standings&gamePk=813024&postseasonSeason=" + year;
        String team = html(page(teamUrl));
        assertTrue(team.contains("name=\"from\" value=\"standings\""));
        String player = html(page(links(team, "/mlb/player/").getFirst()));
        String back = links(player, "/mlb/team/").getFirst();
        assertOnlyReturn(player, "← チーム詳細へ戻る", back);
        assertOnlyReturn(html(page(back)), "← 順位表へ戻る", "/mlb/standings?season=2025");
    }

    @ParameterizedTest
    @ValueSource(strings = {"2021", "2027", "0", "-1", "abc", "2147483648", ""})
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

    @ParameterizedTest
    @ValueSource(ints = {2022, 2023, 2024, 2025, 2026})
    void apiFailuresKeepNavigationOnAllDetailPages(int year) throws Exception {
        // 各APIを失敗させても、エラー画面に戻るための情報と単一の戻るリンクを保持します。
        when(games.getGameDetail(anyLong())).thenThrow(new IllegalStateException());
        when(players.getPlayerProfile(anyLong())).thenThrow(new IllegalStateException());
        when(players.getPlayerHittingYearByYear(anyLong())).thenThrow(new IllegalStateException());
        when(players.getPlayerPitchingYearByYear(anyLong())).thenThrow(new IllegalStateException());
        when(teams.getTeamProfile(anyLong())).thenThrow(new IllegalStateException());
        when(teams.getTeamRoster(anyLong(), anyInt())).thenThrow(new IllegalStateException());
        assertOnlyReturn(html(page(postseasonGame(year))), "← ポストシーズン一覧へ戻る", "/mlb/postseason?season=" + year);
        for (String path : List.of("/mlb/player/10", "/mlb/team/119")) {
            var result = page(path + "?from=postseason&postseasonSeason=" + year + "&gamePk=813024&season=2024&targetDate=2025-10-01");
            var model = result.getModelAndView().getModel();
            assertEquals(year, model.get("postseasonSeason"));
            assertEquals("postseason", model.get("from"));
            assertNotNull(model.get("errorMessage"));
            String back = links(html(result), "/mlb/game/").getFirst();
            assertNavigation(back, year);
            assertOnlyReturn(html(result), "← 試合詳細へ戻る", back);
            if (path.startsWith("/mlb/team/")) {
                // 両方の取得に失敗しても各エラーを表示し、空のロスター表は作成しません。
                String rendered = html(result);
                assertTrue(rendered.contains("role=\"alert\">チーム基本情報の取得に失敗しました。"));
                assertTrue(rendered.contains("role=\"alert\">年度別選手一覧の取得に失敗しました。"));
                assertFalse(rendered.contains("class=\"app-table-scroll\""));
            }
        }
        String player = html(page("/mlb/player/10?teamId=119&season=2024&from=postseason&postseasonSeason=" + year + "&gamePk=813024"));
        String back = links(player, "/mlb/team/").getFirst();
        assertNavigation(back, year);
        assertTrue(back.contains("season=2024"));
        assertOnlyReturn(player, "← チーム詳細へ戻る", back);
    }

    private String postseasonGame() {
        // 共通のポストシーズン試合URLを返します。
        return postseasonGame(2025);
    }

    private String postseasonGame(int year) {
        // ロスター年度とは独立した遷移元の年度を指定します。
        return "/mlb/game/813024?from=postseason&postseasonSeason=" + year;
    }

    private MvcResult page(String url) throws Exception {
        // 実際のSpring MVCとThymeleafで要求を処理し、正常なHTML応答を取得します。
        MvcResult result = mvc.perform(get(url)).andExpect(status().isOk()).andReturn();
        // 共通デザイン基盤の直後に共通UIのスタイルシートを読み込むことを確認します。
        assertTrue(Pattern.compile("<link rel=\"stylesheet\" href=\"/css/layout\\.css\">\\s*"
                + "<link rel=\"stylesheet\" href=\"/css/components\\.css\">").matcher(html(result)).find());
        // 既存の詳細・往復・エラーテストでも、遷移元に対応する共通レイアウトを確認します。
        if ("mlb-detail".equals(result.getModelAndView().getViewName())) {
            assertGameDetailLayout(result);
        } else if ("mlb-team".equals(result.getModelAndView().getViewName())) {
            assertTeamLayout(result);
        } else if ("mlb-player".equals(result.getModelAndView().getViewName())) {
            assertPlayerLayout(result);
        }
        return result;
    }

    private void assertPlayerLayout(MvcResult result) throws Exception {
        // 共通部品を展開し、選手の戻り先に対応するメニューだけを選択します。
        String rendered = html(result);
        var model = result.getModelAndView().getModel();
        String selectedUrl = "/mlb";
        if (model.get("teamId") != null && "standings".equals(model.get("from"))) {
            selectedUrl = "/mlb/standings";
        } else if (model.get("gamePk") != null && Boolean.TRUE.equals(model.get("postseasonReturn"))) {
            selectedUrl = "/mlb/postseason";
        }
        assertTrue(rendered.contains("<body class=\"app-layout\">"));
        assertTrue(rendered.contains("<link rel=\"stylesheet\" href=\"/css/layout.css\">"));
        assertTrue(rendered.contains("<header class=\"app-header\">"));
        assertTrue(rendered.contains(">MLB DATA HUB</span>"));
        assertTrue(rendered.contains(">BASEBALL INFORMATION</span>"));
        assertEquals(3, Pattern.compile("class=\"app-header-news\"").matcher(rendered).results().count());
        assertResponsiveShell(rendered);
        assertTrue(rendered.contains("<main class=\"app-main\" id=\"main-content\" tabindex=\"0\">"));
        String sidebar = Pattern.compile("<aside class=\"app-sidebar\" id=\"app-sidebar\">.*?</aside>", Pattern.DOTALL)
                .matcher(rendered).results().findFirst().orElseThrow().group();
        assertEquals(List.of("/mlb", "/mlb/standings", "/mlb/postseason", "/mlb/teams", "/mlb/players",
                "/mlb/rankings/hitting", "/mlb/rankings/pitching", "/mlb/comparisons/hitting", "/mlb/comparisons/pitching"),
                links(sidebar, "/mlb"));
        assertEquals(1, Pattern.compile("aria-current=\"page\"").matcher(sidebar).results().count());
        assertEquals(1, Pattern.compile("class=\"app-nav-link is-active\"").matcher(sidebar).results().count());
        assertTrue(Pattern.compile("class=\"app-nav-link is-active\" href=\"" + selectedUrl
                + "\"\\s+aria-current=\"page\"").matcher(sidebar).find());

        // 取得できたプロフィールと成績、および取得エラーに対応するカードを確認します。
        var hitting = (List<?>) model.get("hittingSeasons");
        var pitching = (List<?>) model.get("pitchingSeasons");
        boolean hasHitting = hitting != null && !hitting.isEmpty();
        boolean hasPitching = pitching != null && !pitching.isEmpty();
        assertEquals(model.get("playerProfile") != null,
                rendered.contains("aria-label=\"選手プロフィール\""));
        assertTrue(rendered.contains("<section class=\"app-card player-stats\" aria-labelledby=\"hitting-heading\">"));
        assertEquals(hasPitching || model.get("pitchingErrorMessage") != null,
                rendered.contains("<section class=\"app-card player-stats\" aria-labelledby=\"pitching-heading\""));
        assertTrue(Pattern.compile("href=\"/css/layout\\.css\">\\s*"
                + "<link rel=\"stylesheet\" href=\"/css/components\\.css\">\\s*"
                + "<link rel=\"stylesheet\" href=\"/css/team-colors\\.css\">\\s*"
                + "<link rel=\"stylesheet\" href=\"/css/pages/player-detail\\.css\">").matcher(rendered).find());
        assertTrue(rendered.contains("<script src=\"/js/player-detail.js\" defer></script>"));
        assertEquals(hasHitting, rendered.contains("tabindex=\"0\" role=\"region\" aria-label=\"年度別打撃成績\""));
        assertEquals(hasPitching, rendered.contains("tabindex=\"0\" role=\"region\" aria-label=\"年度別投手成績\""));
        int tableCount = (hasHitting ? 1 : 0) + (hasPitching ? 1 : 0);
        assertEquals(tableCount,
                Pattern.compile("class=\"app-table-scroll\"").matcher(rendered).results().count());
        assertEquals(tableCount,
                Pattern.compile("<table class=\"yearly-stats app-table\">").matcher(rendered).results().count());
        assertEquals(hitting != null && hitting.isEmpty(), rendered.contains("年度別打撃成績がありません。"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "?from=standings", "?from=postseason&postseasonSeason=2024"})
    void playerWithoutTeamOrGameReturnsToGameList(String query) throws Exception {
        // 遷移元だけを指定した場合も試合一覧メニューを選択し、直接アクセスと同じ戻り先を表示します。
        String rendered = html(page("/mlb/player/10" + query));
        assertOnlyReturn(rendered, "← 試合一覧へ戻る", "/mlb");
    }

    @ParameterizedTest
    @CsvSource({"true, false", "false, true", "true, true", "false, false"})
    void playerShowsProfileAndAvailableStats(boolean hasHitting, boolean hasPitching) throws Exception {
        // 成績の組み合わせごとに、プロフィールと利用可能な成績を生成します。
        when(players.getPlayerProfile(10)).thenReturn(new MlbPlayerProfile(
                10, "Sample Player", "17", "Sample Team", "Two-Way Player", "L", "R",
                "1994-07-05", 32, "Oshu, Japan", 193, 95, "2018-03-29", 119L));
        when(players.getPlayerHittingYearByYear(10)).thenReturn(hasHitting ? List.of(
                new MlbPlayerHittingSeason("2024", 159, null, 197, 54, 130, 81, 162, 0, ".310", "1.036",
                        108L, "Angels <West>", true, false),
                new MlbPlayerHittingSeason("2025", 158, 611, 172, 55, 102, 109, 187, 20, ".282", "1.014",
                        null, "-", true, true))
                : List.of());
        when(players.getPlayerPitchingYearByYear(10)).thenReturn(hasPitching ? List.of(
                new MlbPlayerPitchingSeason("2023", 23, 23, 10, 5, 0, "3.14", "132.0", 85, 46, null, 167, "1.06",
                        108L, "Angels", true, false),
                new MlbPlayerPitchingSeason("2025", 14, 14, 1, 1, 0, "2.87", "47.0", 38, 15, 9, 62, "1.00",
                        119L, "Dodgers", true, false))
                : List.of());
        String rendered = html(page("/mlb/player/10?teamId=108&season=2025"));

        // 全プロフィール項目と単位を確認します。
        for (String item : List.of("<h2>Sample Player</h2>", "<dt>選手ID</dt><dd>10</dd>",
                "aria-label=\"背番号\">#17</p>", "<p>Sample Team</p>", "player-hero team-id-119",
                "<p>Two-Way Player</p>", "<dt>投打</dt><dd>L / R</dd>",
                "<dt>生年月日</dt><dd>1994-07-05</dd>", "<dt>年齢</dt><dd>32歳</dd>", "<dt>出身地</dt><dd>Oshu, Japan</dd>",
                "<dt>身長</dt><dd>193 cm</dd>", "<dt>体重</dt><dd>95 kg</dd>", "<dt>MLBデビュー日</dt><dd>2018-03-29</dd>")) {
            assertTrue(rendered.contains(item), item);
        }
        assertTrue(rendered.indexOf("MLB 選手詳細</h1>") < rendered.indexOf("aria-label=\"選手プロフィール\""));
        assertTrue(rendered.indexOf("aria-label=\"選手プロフィール\"") < rendered.indexOf("id=\"hitting-heading\""));

        // 表ごとに列順、年度順、0と欠損値、スクロール領域外の略語説明を確認します。
        if (hasHitting) {
            assertPlayerStatsTable(rendered, "年度別打撃成績",
                    List.of("年度", "所属球団", "試合", "打数", "安打", "本塁打", "打点", "四球", "三振", "盗塁", "打率", "OPS"),
                    List.of("2024", "2025"),
                    List.of("159", "-", "197", "54", "130", "81", "162", "0", ".310", "1.036"),
                    "OPS：出塁率＋長打率");
            assertTrue(rendered.contains("player-season-row team-id-108"));
            assertTrue(rendered.contains("class=\"player-season-row\" data-season-total=\"true\""));
            assertTrue(rendered.contains("<td>Angels &lt;West&gt;</td>"));
            assertTrue(rendered.contains("data-chart-value=\"55\">55</td>"));
            assertTrue(rendered.contains("app-table-number player-stat-highlight"));
        }
        if (hasPitching) {
            assertTrue(rendered.indexOf("id=\"hitting-heading\"") < rendered.indexOf("id=\"pitching-heading\""));
            assertPlayerStatsTable(rendered, "年度別投手成績",
                    List.of("年度", "所属球団", "登板", "先発", "勝利", "敗戦", "セーブ", "防御率", "投球回", "被安打", "自責点", "与四球", "奪三振", "WHIP"),
                    List.of("2023", "2025"),
                    List.of("23", "23", "10", "5", "0", "3.14", "132.0", "85", "46", "-", "167", "1.06"),
                    "WHIP：1投球回あたりの被安打と与四球の合計");
        }
        assertOnlyReturn(rendered, "← チーム詳細へ戻る",
                "/mlb/team/108?season=2025&from=&postseasonSeason=&gamePk=&targetDate=");
    }

    private void assertPlayerStatsTable(String rendered, String label, List<String> columns, List<String> years,
                                        List<String> firstRowValues, String description) {
        // 表だけを囲むスクロール領域と、その外にある略語説明を確認します。
        String table = Pattern.compile("<div class=\"app-table-scroll\" tabindex=\"0\" role=\"region\" aria-label=\"" + label + "\">"
                + "\\s*<table class=\"yearly-stats app-table\">(.*?)</table>\\s*</div>\\s*"
                + Pattern.quote("<p class=\"player-stats-note\">" + description + "</p>"), Pattern.DOTALL)
                .matcher(rendered).results().findFirst().orElseThrow().group(1);
        assertEquals(columns, Pattern.compile("<th scope=\"col\"(?: class=\"[^\"]*\")?>([^<]*)</th>")
                .matcher(table).results().map(match -> match.group(1)).toList());
        assertEquals(years, Pattern.compile("<th scope=\"row\" class=\"app-table-center(?: app-sticky-column)?\">([^<]*)</th>")
                .matcher(table).results().map(match -> match.group(1)).toList());
        String row = Pattern.compile("<th scope=\"row\" class=\"app-table-center(?: app-sticky-column)?\">"
                + years.getFirst() + "</th>(.*?)</tr>", Pattern.DOTALL)
                .matcher(table).results().findFirst().orElseThrow().group(1);
        assertEquals(firstRowValues, Pattern.compile("<td class=\"app-table-number[^\"]*\"[^>]*>([^<]*)</td>")
                .matcher(row).results().map(match -> match.group(1)).toList());
        assertTrue(table.contains("app-table-center app-sticky-column"));
    }

    @ParameterizedTest
    @CsvSource({
        "true, false, false",
        "false, true, false",
        "false, false, true",
        "true, true, true"
    })
    void playerShowsIndependentErrorsAndKeepsAvailableData(boolean profileError, boolean hittingError,
                                                            boolean pitchingError) throws Exception {
        // 失敗する取得処理だけを例外にし、残りの情報は表示できる状態にします。
        if (profileError) {
            when(players.getPlayerProfile(10)).thenThrow(new IllegalStateException());
        } else {
            when(players.getPlayerProfile(10)).thenReturn(new MlbPlayerProfile(
                    10, "Sample Player", "-", "-", "-", "-", "-", "-", null, "-", null, null, "-", null));
        }
        if (hittingError) {
            when(players.getPlayerHittingYearByYear(10)).thenThrow(new IllegalStateException());
        } else {
            when(players.getPlayerHittingYearByYear(10)).thenReturn(List.of(
                    new MlbPlayerHittingSeason("2024", 1, 2, 0, 0, 0, 0, 0, 0, ".000", ".000", null, "-", true, false)));
        }
        if (pitchingError) {
            when(players.getPlayerPitchingYearByYear(10)).thenThrow(new IllegalStateException());
        } else {
            when(players.getPlayerPitchingYearByYear(10)).thenReturn(List.of(
                    new MlbPlayerPitchingSeason("2024", 1, 1, 0, 0, 0, "0.00", "1.0", 0, 0, 0, 1, "0.00",
                            null, "-", true, false)));
        }

        // 失敗した情報に対応するアラートと、取得できた情報、元の試合へのリンクを確認します。
        String rendered = html(page("/mlb/player/10?gamePk=813024&targetDate=2025-10-01"
                + "&from=postseason&postseasonSeason=2024"));
        assertEquals(profileError, rendered.contains("role=\"alert\">MLB選手プロフィールの取得に失敗しました。"));
        assertEquals(hittingError, rendered.contains("role=\"alert\">年度別打撃成績の取得に失敗しました。"));
        assertEquals(pitchingError, rendered.contains("role=\"alert\">年度別投手成績の取得に失敗しました。"));
        if (!profileError) {
            assertTrue(rendered.contains("<h2>Sample Player</h2>"));
            for (String label : List.of("年齢", "身長", "体重")) {
                assertTrue(rendered.contains("<dt>" + label + "</dt><dd>-</dd>"));
            }
        }
        assertOnlyReturn(rendered, "← 試合詳細へ戻る",
                "/mlb/game/813024?targetDate=2025-10-01&from=postseason&postseasonSeason=2024");
    }

    private void assertTeamLayout(MvcResult result) throws Exception {
        // 成功・失敗とも共通部品を展開し、既存の戻り先に対応するメニューを選択します。
        String rendered = html(result);
        var model = result.getModelAndView().getModel();
        String selectedUrl = "/mlb";
        if ("standings".equals(model.get("from"))) {
            selectedUrl = "/mlb/standings";
        } else if (model.get("gamePk") != null && Boolean.TRUE.equals(model.get("postseasonReturn"))) {
            selectedUrl = "/mlb/postseason";
        }
        assertTrue(rendered.contains("<body class=\"app-layout\">"));
        assertTrue(rendered.contains("href=\"/css/layout.css\""));
        assertTrue(rendered.contains("<header class=\"app-header\">"));
        assertTrue(rendered.contains("MLB DATA HUB"));
        assertTrue(rendered.contains("BASEBALL INFORMATION"));
        assertEquals(3, Pattern.compile("class=\"app-header-news\"").matcher(rendered).results().count());
        assertResponsiveShell(rendered);
        assertTrue(rendered.contains("<main class=\"app-main\" id=\"main-content\" tabindex=\"0\">"));
        String sidebar = Pattern.compile("<aside class=\"app-sidebar\" id=\"app-sidebar\">.*?</aside>", Pattern.DOTALL)
                .matcher(rendered).results().findFirst().orElseThrow().group();
        assertEquals(List.of("/mlb", "/mlb/standings", "/mlb/postseason", "/mlb/teams", "/mlb/players",
                "/mlb/rankings/hitting", "/mlb/rankings/pitching", "/mlb/comparisons/hitting", "/mlb/comparisons/pitching"),
                links(sidebar, "/mlb"));
        assertEquals(1, Pattern.compile("aria-current=\"page\"").matcher(rendered).results().count());
        assertEquals(1, Pattern.compile("class=\"app-nav-link is-active\"").matcher(rendered).results().count());
        assertTrue(Pattern.compile("class=\"app-nav-link is-active\" href=\"" + selectedUrl
                + "\"\\s+aria-current=\"page\"").matcher(sidebar).find());

        // プロフィールの有無によらずロスターカードと年度フォームを表示します。
        assertEquals(model.get("teamProfile") != null, rendered.contains("id=\"team-profile-heading\""));
        assertEquals(model.get("teamProfile") != null, rendered.contains("aria-label=\"チームタイトル\""));
        assertTrue(rendered.contains("<section class=\"app-card\" aria-labelledby=\"roster-heading\">"));
        assertTrue(Pattern.compile("href=\"/css/layout\\.css\">\\s*"
                + "<link rel=\"stylesheet\" href=\"/css/components\\.css\">\\s*"
                + "<link rel=\"stylesheet\" href=\"/css/team-colors\\.css\">\\s*"
                + "<link rel=\"stylesheet\" href=\"/css/pages/team-detail\\.css\">")
                .matcher(rendered).find());
        assertTrue(rendered.contains("<script src=\"/js/team-detail.js\" defer></script>"));
        assertTrue(rendered.contains("<form class=\"team-season-form\" method=\"get\" action=\"/mlb/team/"
                + model.get("teamId") + "\">"));
        assertTrue(Pattern.compile("type=\"number\" id=\"season\" name=\"season\" min=\"1876\"\\s+max=\""
                + currentTeamYear() + "\"").matcher(rendered).find());
        assertTrue(rendered.contains("step=\"1\" required"));
        assertTrue(rendered.contains("<button type=\"submit\" class=\"app-button app-button-primary\">表示</button>"));
    }

    private int currentTeamYear() {
        // 年度フォームが採用する日本時間の現在年を取得します。
        return java.time.LocalDate.now(java.time.ZoneId.of("Asia/Tokyo")).getYear();
    }

    @ParameterizedTest
    @ValueSource(longs = {108L, 119L, 999L})
    void teamTitleUsesProfileIdAndEscapesApiText(long id) throws Exception {
        // 既知球団と未定義IDで同じテーマクラスを生成し、API文字列を安全に表示します。
        when(teams.getTeamProfile(id)).thenReturn(
                new MlbTeamProfile(id, "<em>Team</em>", "ABC", "NL", "Division", "Ballpark"));
        when(teams.getTeamRoster(id, 2025)).thenReturn(List.of(
                new MlbTeamRosterPlayer(null, "A & B <em>", "00", "Two-Way Player"),
                new MlbTeamRosterPlayer(10L, "Player", "1", "-")));
        var result = page("/mlb/team/" + id + "?season=2025");
        assertTeamLayout(result);
        String rendered = html(result);
        assertTrue(rendered.contains("class=\"app-card team-theme team-hero team-id-" + id + "\""));
        assertTrue(rendered.contains("<h2>&lt;em&gt;Team&lt;/em&gt;</h2>"));
        assertTrue(rendered.contains("<span>ABC</span>"));
        assertTrue(rendered.contains("<span>Division</span>"));
        assertTrue(rendered.contains("class=\"team-venue\">Ballpark</p>"));
        assertTrue(rendered.contains("class=\"team-roster-total\">全2名</p>"));
        assertTrue(rendered.contains("data-player-name=\"A &amp; B &lt;em&gt;\""));
        assertTrue(rendered.contains("data-position=\"Two-Way Player\""));
        assertTrue(rendered.contains("data-position=\"-\""));
        assertEquals(1, links(rendered, "/mlb/player/").size());
    }

    @Test
    void teamColorStylesheetDefinesEachMajorLeagueIdOnce() throws Exception {
        // 配信されるCSSから4色を持つ球団定義を読み取り、IDの漏れや重複を検出します。
        String styles = html(mvc.perform(get("/css/team-colors.css")).andExpect(status().isOk()).andReturn());
        assertTrue(styles.contains(".team-theme {"));
        assertTrue(styles.contains("--team-primary: #152B45;"));
        var definitions = Pattern.compile("\\.team-id-(\\d+) \\{ --team-primary:#[\\dA-F]{6}; "
                + "--team-secondary:#[\\dA-F]{6}; --team-on-primary:#[\\dA-F]{6}; --team-tint:#[\\dA-F]{6}; \\}")
                .matcher(styles).results().map(match -> Integer.parseInt(match.group(1))).sorted().toList();
        assertEquals(List.of(108, 109, 110, 111, 112, 113, 114, 115, 116, 117, 118, 119, 120, 121,
                133, 134, 135, 136, 137, 138, 139, 140, 141, 142, 143, 144, 145, 146, 147, 158), definitions);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "?from=postseason&postseasonSeason=2024"})
    void teamWithoutGameShowsRosterAndReturnsViaPlayerToGameList(String query) throws Exception {
        // 直接アクセスと試合IDなしのポストシーズン指定で、無効な選手IDは名前だけを表示します。
        int year = currentTeamYear();
        when(teams.getTeamRoster(119, year)).thenReturn(List.of(
                new MlbTeamRosterPlayer(10L, "Batter", "1", "OF"),
                new MlbTeamRosterPlayer(null, "Unknown ID", "-", "-"),
                new MlbTeamRosterPlayer(0L, "Zero ID", "-", "-"),
                new MlbTeamRosterPlayer(-1L, "Negative ID", "-", "-")));
        String team = html(page("/mlb/team/119" + query));
        assertTrue(team.contains("value=\"" + year + "\" step=\"1\" required"));
        assertEquals(3, Pattern.compile("<section class=\"app-card(?: |\")").matcher(team).results().count());
        assertTrue(team.contains("<h2>Dodgers</h2>"));
        assertTrue(team.contains("team-id-119"));
        assertTrue(team.contains("全4名"));
        assertTrue(team.contains("<dt>チームID</dt><dd>119</dd>"));
        assertTrue(team.contains("<dt>略称</dt><dd>LAD</dd>"));
        assertTrue(team.contains("<dt>リーグ</dt><dd>NL</dd>"));
        assertTrue(team.contains("<dt>地区</dt><dd>West</dd>"));
        assertTrue(team.contains("<dt>本拠地</dt><dd>Park</dd>"));
        assertTrue(team.contains("class=\"app-table-scroll\" tabindex=\"0\" role=\"region\" aria-label=\"年度別選手一覧\""));
        assertTrue(team.contains("<table class=\"yearly-stats app-table\">"));
        assertTrue(team.contains("<th scope=\"col\" class=\"app-sticky-column\">選手名</th>"));
        assertTrue(team.contains("<td class=\"app-sticky-column\">"));
        assertEquals(List.of("背番号", "選手名", "ポジション"),
                Pattern.compile("<th scope=\"col\"(?: class=\"[^\"]*\")?>([^<]+)</th>")
                .matcher(team).results().map(column -> column.group(1)).toList());
        for (String name : List.of("Unknown ID", "Zero ID", "Negative ID")) {
            assertTrue(team.contains("<span>" + name + "</span>"));
        }
        var playerLinks = links(team, "/mlb/player/");
        assertEquals(1, playerLinks.size());
        assertTrue(playerLinks.getFirst().startsWith("/mlb/player/10?teamId=119&season=" + year + "&"));
        String player = html(page(playerLinks.getFirst()));
        String backToTeam = links(player, "/mlb/team/").getFirst();
        assertOnlyReturn(player, "← チーム詳細へ戻る", backToTeam);
        assertOnlyReturn(html(page(backToTeam)), "← 試合一覧へ戻る", "/mlb");
    }

    @ParameterizedTest
    @CsvSource({"true,false", "false,true"})
    void teamShowsIndependentProfileAndRosterFailures(boolean profileFails, boolean rosterFails) throws Exception {
        // 片方のAPIが失敗しても、もう片方の結果と年度フォームを描画します。
        if (profileFails) {
            when(teams.getTeamProfile(119)).thenThrow(new IllegalStateException());
        }
        if (rosterFails) {
            when(teams.getTeamRoster(119, 2024)).thenThrow(new IllegalStateException());
        }
        String rendered = html(page("/mlb/team/119?season=2024&from=standings"));
        assertEquals(profileFails, rendered.contains("role=\"alert\">チーム基本情報の取得に失敗しました。"));
        assertEquals(rosterFails, rendered.contains("role=\"alert\">年度別選手一覧の取得に失敗しました。"));
        assertEquals(!rosterFails, rendered.contains("class=\"app-table-scroll\""));
        assertEquals(!rosterFails, rendered.contains("class=\"team-roster-total\">全1名</p>"));
        assertEquals(!profileFails, rendered.contains("team-id-119"));
        assertTrue(rendered.contains("value=\"2024\" step=\"1\" required"));
        assertOnlyReturn(rendered, "← 順位表へ戻る", "/mlb/standings?season=2024");
    }

    @ParameterizedTest
    @ValueSource(strings = {"1875", "abc"})
    void invalidTeamRosterYearKeepsProfileAndSkipsRoster(String season) throws Exception {
        // 不正年度ではプロフィールだけを取得し、年度エラーと再入力フォームを表示します。
        String rendered = html(page("/mlb/team/119?season=" + season));
        verify(teams).getTeamProfile(119);
        verify(teams, never()).getTeamRoster(anyLong(), anyInt());
        assertTrue(rendered.contains("<h2>Dodgers</h2>"));
        assertTrue(rendered.contains("role=\"alert\">年度は1876年から"));
        assertFalse(rendered.contains("class=\"app-table-scroll\""));
        assertFalse(rendered.contains("class=\"team-roster-total\""));
        assertOnlyReturn(rendered, "← 試合一覧へ戻る", "/mlb");
    }

    @Test
    void emptyRosterKeepsBothCardsAndUsesTheChangedStandingsYear() throws Exception {
        // 順位表経由で年度を変更し、空のロスターを表示した場合も変更後の年度へ戻します。
        when(teams.getTeamRoster(119, 2023)).thenReturn(List.of());
        String rendered = html(page("/mlb/team/119?season=2023&from=standings"));
        assertTrue(rendered.contains("指定年度の選手情報がありません。"));
        assertTrue(rendered.contains("class=\"team-roster-total\">全0名</p>"));
        assertTrue(rendered.contains("value=\"2023\" step=\"1\" required"));
        assertTrue(rendered.contains("name=\"from\" value=\"standings\""));
        assertFalse(rendered.contains("<table"));
        assertFalse(rendered.contains("class=\"app-table-scroll\""));
        assertOnlyReturn(rendered, "← 順位表へ戻る", "/mlb/standings?season=2023");
    }

    private void assertGameDetailLayout(MvcResult result) throws Exception {
        // 共通部品とニュース3行を展開し、Controllerの判定に応じたメニューを1つだけ選択します。
        String rendered = html(result);
        boolean postseasonReturn = Boolean.TRUE.equals(result.getModelAndView().getModel().get("postseasonReturn"));
        String selectedUrl = postseasonReturn ? "/mlb/postseason" : "/mlb";
        assertTrue(rendered.contains("<body class=\"app-layout\">"));
        assertTrue(Pattern.compile("<link rel=\"stylesheet\" href=\"/css/layout\\.css\">\\s*"
                + "<link rel=\"stylesheet\" href=\"/css/components\\.css\">\\s*"
                + "<link rel=\"stylesheet\" href=\"/css/pages/game-detail\\.css\">").matcher(rendered).find());
        assertTrue(rendered.contains("<header class=\"app-header\">"));
        assertTrue(rendered.contains(">MLB DATA HUB</span>"));
        assertTrue(rendered.contains(">BASEBALL INFORMATION</span>"));
        assertEquals(3, Pattern.compile("class=\"app-header-news\"").matcher(rendered).results().count());
        assertResponsiveShell(rendered);
        assertTrue(rendered.contains("<aside class=\"app-sidebar\" id=\"app-sidebar\">"));
        assertTrue(rendered.contains("<main class=\"app-main\" id=\"main-content\" tabindex=\"0\">"));
        assertEquals(1, Pattern.compile("aria-current=\"page\"").matcher(rendered).results().count());
        assertEquals(1, Pattern.compile("class=\"app-nav-link is-active\"").matcher(rendered).results().count());
        assertTrue(Pattern.compile("<a class=\"app-nav-link is-active\" href=\"" + selectedUrl
                + "\"\\s+aria-current=\"page\">").matcher(rendered).find());
        assertEquals(List.of("/mlb/standings"), links(rendered, "/mlb/standings"));
        assertTrue(links(rendered, "/mlb/postseason").contains("/mlb/postseason"));

        // 取得成功時だけ試合結果、投手結果3件と両チームのカードを表示します。
        int expectedCards = result.getModelAndView().getModel().get("gameDetail") == null ? 0 : 6;
        assertEquals(expectedCards, Pattern.compile("<(?:section|div) class=\"app-card ")
                .matcher(rendered).results().count());
        if (expectedCards == 0) {
            assertFalse(rendered.contains("<table"));
            assertFalse(rendered.contains("class=\"app-table-scroll\""));
            assertFalse(rendered.contains("id=\"pitcher-decisions-heading\""));
            assertFalse(rendered.contains("id=\"game-players-heading\""));
            assertFalse(rendered.contains("class=\"game-stat-legend\""));
        } else {
            assertTrue(rendered.contains("class=\"app-card game-result\" aria-label=\"試合情報\""));
            assertTrue(rendered.contains("class=\"app-card game-team-card\" aria-label=\"ビジターチーム成績\""));
            assertTrue(rendered.contains("class=\"app-card game-team-card\" aria-label=\"ホームチーム成績\""));
            String[] sections = {"aria-label=\"試合情報\"", "id=\"pitcher-decisions-heading\">投手結果",
                    "id=\"game-players-heading\">出場選手", "aria-label=\"ビジターチーム成績\"",
                    "aria-label=\"ホームチーム成績\"", "class=\"game-stat-legend\""};
            int previous = -1;
            for (String section : sections) {
                int position = rendered.indexOf(section);
                assertTrue(position > previous, section + " の表示順");
                previous = position;
            }
            assertEquals(List.of("AWAY", "HOME", "AWAY", "HOME"),
                    Pattern.compile("<p class=\"game-side-label\" lang=\"en\">([^<]+)</p>")
                            .matcher(rendered).results().map(match -> match.group(1)).toList());
            assertEquals(3, Pattern.compile("class=\"app-card game-decision game-decision-[a-z]+\"")
                    .matcher(rendered).results().count());
            assertEquals(1, Pattern.compile("ゴールドの数値：本塁打1本以上・奪三振10個以上")
                    .matcher(rendered).results().count());
        }
    }

    private MlbTeamPlayers completeLineup(long baseId, String prefix, int atBats, Integer homeRuns, Integer strikeOuts) {
        // 両チームを識別できる選手IDと成績を使い、野手・投手の全区分を用意します。
        return new MlbTeamPlayers(
                List.of(new MlbBatter(baseId, 1, prefix + " Starter", false, 0, atBats, 1, homeRuns, 0, 0)),
                List.of(new MlbBatter(baseId + 1, 1, prefix + " Substitute", true, 1, 1, null, homeRuns, null, null)),
                new MlbPitcher(baseId + 2, prefix + " Starting Pitcher", "6.2", 1, 0, 0, 0, strikeOuts),
                List.of(new MlbPitcher(baseId + 3, prefix + " Relief Pitcher", "1.0", 0, 0, 0, 0, strikeOuts)),
                new MlbPitcher(baseId + 4, prefix + " Final Pitcher", "0.2", null, null, null, null, strikeOuts));
    }

    @ParameterizedTest
    @CsvSource({"7, , , false, false", "9, 0, 9, false, false", "9, 1, 9, true, false", "12, 0, 10, false, true",
            "18, 2, 11, true, true", "9, , , false, false"})
    void gameDetailKeepsAllElevenTablesAndVariableInnings(int inningCount, Integer homeRuns,
            Integer strikeOuts, boolean homeRunHighlight, boolean strikeOutHighlight) throws Exception {
        // 短縮試合・通常回・延長戦と、本塁打・奪三振の独立した強調境界値を用意します。
        var innings = java.util.stream.IntStream.rangeClosed(1, inningCount)
                .mapToObj(number -> new MlbInningScore(number, number == inningCount ? null : 0, 1)).toList();
        when(games.getGameDetail(813024)).thenReturn(new MlbGameDetail(813024,
                "2026-08-20 10:00:00", 113L, "Away Team", 0, 119L, "Home Team", 1, "Final", "Park",
                innings, null, 0, 1, null, "Winner", "Loser", "Save",
                completeLineup(100, "Away", 2, homeRuns, strikeOuts),
                completeLineup(200, "Home", 3, homeRuns, strikeOuts)));
        String rendered = html(page("/mlb/game/813024?targetDate=2026-08-20"));
        var regions = Pattern.compile("<div class=\"app-table-scroll\" tabindex=\"0\" role=\"region\" aria-label=\"([^\"]+)\"[^>]*>(.*?)</div>",
                Pattern.DOTALL).matcher(rendered).results().toList();
        assertEquals(11, regions.size());
        assertEquals(11, Pattern.compile("<table(?:\\s|>)").matcher(rendered).results().count());
        assertEquals(List.of("スコアボード", "ビジター先発野手成績", "ビジター途中出場野手成績", "ビジター先発投手成績",
                "ビジター中継ぎ投手成績", "ビジター最終登板投手成績", "ホーム先発野手成績", "ホーム途中出場野手成績",
                "ホーム先発投手成績", "ホーム中継ぎ投手成績", "ホーム最終登板投手成績"),
                regions.stream().map(region -> region.group(1)).toList());
        long[] expectedPlayers = {100, 101, 102, 103, 104, 200, 201, 202, 203, 204};
        // 各区分で日本語の7列と選手リンクを維持し、対象列のセルだけを強調します。
        for (int index = 0; index < regions.size(); index++) {
            String table = regions.get(index).group(2);
            assertEquals(1, Pattern.compile("<table(?:\\s|>)").matcher(table).results().count());
            assertTrue(table.contains("app-sticky-column"), "試合詳細の各テーブルに固定列を設定します。");
            if (index > 0) {
                assertTrue(table.contains("href=\"/mlb/player/" + expectedPlayers[index - 1] + "?"));
                boolean batting = regions.get(index).group(1).contains("野手");
                String battingOrder = regions.get(index).group(1).contains("途中出場") ? "打順枠" : "打順";
                List<String> expectedColumns = batting ? List.of(battingOrder, "選手", "打数", "安打", "本塁打", "四球", "盗塁")
                        : List.of("選手", "投球回", "被安打", "失点", "自責点", "四球", "奪三振");
                assertEquals(expectedColumns, Pattern.compile("<th scope=\"col\"[^>]*>([^<]*)</th>")
                        .matcher(table).results().map(match -> match.group(1)).toList());
                var cells = Pattern.compile("<td class=\"([^\"]*)\">([^<]*)</td>")
                        .matcher(table).results().toList();
                var cell = cells.get(batting ? 3 : 5);
                boolean highlighted = batting ? homeRunHighlight : strikeOutHighlight;
                assertEquals(highlighted ? "app-table-number game-stat-highlight" : "app-table-number", cell.group(1));
                assertEquals(java.util.Objects.toString(batting ? homeRuns : strikeOuts, "-"), cell.group(2));
                assertEquals(highlighted ? 1 : 0,
                        cells.stream().filter(value -> value.group(1).contains("game-stat-highlight")).count());
            }
        }
        // スコアボードの全イニング、合計欄の0と欠損、投手結果を確認します。
        String scoreboard = regions.getFirst().group(2);
        assertTrue(scoreboard.contains("class=\"app-table game-scoreboard\""));
        var expectedScoreHeaders = new java.util.ArrayList<>(List.of("チーム名"));
        java.util.stream.IntStream.rangeClosed(1, inningCount).mapToObj(String::valueOf).forEach(expectedScoreHeaders::add);
        expectedScoreHeaders.addAll(List.of("R", "H", "E"));
        assertEquals(expectedScoreHeaders, Pattern.compile("<th scope=\"col\"[^>]*>([^<]*)</th>")
                .matcher(scoreboard).results().map(match -> match.group(1)).toList());
        assertTrue(scoreboard.contains("class=\"app-table-center\">0</td>"));
        assertTrue(scoreboard.contains("class=\"app-table-center\">-</td>"));
        assertEquals(List.of("0", "-", "0", "1", "1", "-"), Pattern.compile("<td class=\"total app-table-number\">([^<]*)</td>")
                .matcher(scoreboard).results().map(match -> match.group(1)).toList());
        assertTrue(regions.get(1).group(2).contains(">2</td>"));
        assertTrue(regions.get(6).group(2).contains(">3</td>"));
        assertTrue(regions.get(3).group(2).contains(">6.2</td>"));
        assertTrue(regions.get(8).group(2).contains(">6.2</td>"));
        assertEquals(List.of("Winner", "Loser", "Save"),
                Pattern.compile("<dd>([^<]*)</dd>").matcher(rendered).results().map(match -> match.group(1)).toList());
        assertEquals(List.of("勝利投手", "敗戦投手", "セーブ"),
                Pattern.compile("<dt>([^<]*)</dt>").matcher(rendered).results().map(match -> match.group(1)).toList());
        assertTrue(rendered.contains("<span class=\"app-status app-status-final\">終了</span>"));
        assertEquals(List.of("0", "1"),
                Pattern.compile("<span class=\"game-score\">([^<]*)</span>").matcher(rendered).results().map(match -> match.group(1)).toList());
        assertEquals(List.of("Away Team", "Home Team"),
                Pattern.compile("<p class=\"game-team-name\">\\s*<a[^>]*>([^<]*)</a>")
                        .matcher(rendered).results().map(match -> match.group(1)).toList());
        assertTrue(rendered.contains("開始日時：<span>2026-08-20 10:00:00</span> JST"));
        assertEquals(6, links(rendered, "/mlb/team/").size());
        assertEquals(10, links(rendered, "/mlb/player/").size());
        assertOnlyReturn(rendered, "← 試合一覧へ戻る", "/mlb?targetDate=2026-08-20");
    }

    @Test
    void emptyGameDetailDoesNotCreateEmptyScrollRegionsOrTeamLinks() throws Exception {
        // 未開始試合と欠損ID・得点を再現し、カード内の空表示と通常テキストを維持します。
        var empty = new MlbTeamPlayers(List.of(), List.of(), null, List.of(), null);
        when(games.getGameDetail(813024)).thenReturn(new MlbGameDetail(813024,
                "2026-08-20 10:00:00", null, "Away Team", null, null, "Home Team", null,
                "Preview", "-", List.of(), null, null, null, null, "-", "-", "-", empty, empty));
        String rendered = html(page("/mlb/game/813024"));
        assertTrue(rendered.contains("イニング別スコアはまだありません。"));
        assertTrue(rendered.contains("<span>Away Team</span>"));
        assertTrue(rendered.contains("<span>Home Team</span>"));
        assertEquals(List.of("-", "-"),
                Pattern.compile("<span class=\"game-score\">([^<]*)</span>").matcher(rendered).results().map(match -> match.group(1)).toList());
        assertEquals(List.of("-", "-", "-"),
                Pattern.compile("<dd>([^<]*)</dd>").matcher(rendered).results().map(match -> match.group(1)).toList());
        assertTrue(rendered.contains("<span class=\"app-status app-status-unknown\">Preview</span>"));
        assertTrue(rendered.contains("<p>-</p>"));
        assertFalse(rendered.contains("<h5>途中出場</h5>"));
        assertFalse(rendered.contains("<table"));
        assertFalse(rendered.contains("class=\"app-table-scroll\""));
        assertTrue(links(rendered, "/mlb/team/").isEmpty());
        assertTrue(links(rendered, "/mlb/player/").isEmpty());
        assertOnlyReturn(rendered, "← 試合一覧へ戻る", "/mlb");
    }

    @ParameterizedTest
    @CsvSource({
        "In Progress, 試合中, app-status-live",
        "Scheduled, 開始前, app-status-scheduled",
        "<b>Review</b>, &lt;b&gt;Review&lt;/b&gt;, app-status-unknown",
        ", -, app-status-unknown"
    })
    void gameDetailRendersStatusThroughSharedFragment(String statusValue, String label, String cssClass) throws Exception {
        // 開始前や試合中の状態と未定義文字列を渡し、共通Fragmentが安全に表示することを確認します。
        var empty = new MlbTeamPlayers(List.of(), List.of(), null, List.of(), null);
        when(games.getGameDetail(813024)).thenReturn(new MlbGameDetail(813024,
                "2026-08-20 10:00:00", null, "Away Team", null, null, "Home Team", null,
                statusValue, "-", List.of(), null, null, null, null, "-", "-", "-", empty, empty));
        String rendered = html(page("/mlb/game/813024"));
        assertTrue(rendered.contains("<span class=\"app-status " + cssClass + "\">" + label + "</span>"));
        assertFalse(rendered.contains("<b>Review</b>"));
    }

    @Test
    void gameDetailShowsOnlyTablesWithAvailableStats() throws Exception {
        // Awayに先発野手、Homeに先発投手だけがいる試合で、両カードと2つの成績表を維持します。
        var away = new MlbTeamPlayers(List.of(new MlbBatter(1, 1, "Batter", false, 0, 1, 1, 0, 0, 0)),
                List.of(), null, List.of(), null);
        var home = new MlbTeamPlayers(List.of(), List.of(), new MlbPitcher(2, "Pitcher", "1.0", 0, 0, 0, 0, 0),
                List.of(), null);
        when(games.getGameDetail(813024)).thenReturn(new MlbGameDetail(813024,
                "2026-08-20 10:00:00", 113L, "Away Team", null, 119L, "Home Team", null,
                "In Progress", "Park", List.of(), null, null, null, null, "-", "-", "-", away, home));
        String rendered = html(page("/mlb/game/813024"));
        assertEquals(List.of("ビジター先発野手成績", "ホーム先発投手成績"),
                Pattern.compile("<div class=\"app-table-scroll\" tabindex=\"0\" role=\"region\" aria-label=\"([^\"]+)\"")
                        .matcher(rendered).results().map(match -> match.group(1)).toList());
        assertEquals(2, Pattern.compile("<table(?:\\s|>)").matcher(rendered).results().count());
        assertFalse(rendered.contains("<h5>途中出場</h5>"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "?targetDate=2026-08-20", "?from=postseason&postseasonSeason=abc",
            "?from=postseason&postseasonSeason=2021"})
    void failedGameDetailKeepsDefaultMenuAndSafeReturn(String query) throws Exception {
        // 通常経路と不正年度で取得に失敗しても、共通部品と試合ID・エラー・戻るリンクを表示します。
        when(games.getGameDetail(813024)).thenThrow(new IllegalStateException());
        String rendered = html(page("/mlb/game/813024" + query));
        assertTrue(rendered.contains("gamePk：<span>813024</span>"));
        assertTrue(rendered.contains("role=\"alert\">MLB試合詳細情報の取得に失敗しました。"));
        assertOnlyReturn(rendered, "← 試合一覧へ戻る", query.contains("targetDate") ? "/mlb?targetDate=2026-08-20" : "/mlb");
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

    private void assertNavigation(String url, int year) {
        // 試合IDとポストシーズンの年度・遷移元がURL内に保持されることを確認します。
        assertTrue(url.contains("813024"), url);
        assertTrue(url.contains("from=postseason"), url);
        assertTrue(url.contains("postseasonSeason=" + year), url);
    }

    private void assertSeasonForm(String html, int year) {
        // GETフォーム・降順の5選択肢・単一の選択状態・フォーム直下の補足文を確認します。
        assertPostseasonLayout(html);
        assertTrue(html.contains("<form method=\"get\" action=\"/mlb/postseason\" class=\"postseason-season-form\">"));
        assertTrue(html.contains("<label for=\"season\" class=\"app-form-label\">対象年度</label>"));
        assertTrue(html.contains("<select id=\"season\" name=\"season\""
                + " aria-describedby=\"season-note\" class=\"app-select\">"));
        var options = Pattern.compile("<option([^>]*)>([^<]*)</option>").matcher(html).results().toList();
        assertEquals(List.of("2026年", "2025年", "2024年", "2023年", "2022年"),
                options.stream().map(option -> option.group(2)).toList());
        var selected = options.stream().filter(option -> option.group(1).contains("selected=\"selected\"")).toList();
        assertEquals(1, selected.size());
        assertTrue(selected.getFirst().group(1).contains("value=\"" + year + "\""));
        assertTrue(html.contains("<button type=\"submit\" class=\"app-button app-button-primary\">表示</button>"));
        assertTrue(Pattern.compile("</form>\\s*<p id=\"season-note\">2021年以前の年度は未実装です。</p>").matcher(html).find());
    }

    private void assertPostseasonLayout(String rendered) {
        // 正常・空・エラーのいずれでも共通部品を展開し、ポストシーズンだけを選択状態にします。
        assertTrue(rendered.contains("<body class=\"app-layout\">"));
        assertTrue(Pattern.compile("<link rel=\"stylesheet\" href=\"/css/layout\\.css\">\\s*"
                + "<link rel=\"stylesheet\" href=\"/css/components\\.css\">\\s*"
                + "<link rel=\"stylesheet\" href=\"/css/pages/postseason\\.css\">").matcher(rendered).find());
        assertTrue(rendered.contains("<header class=\"app-header\">"));
        assertTrue(rendered.contains(">MLB DATA HUB</span>"));
        assertTrue(rendered.contains(">BASEBALL INFORMATION</span>"));
        assertEquals(3, Pattern.compile("class=\"app-header-news\"").matcher(rendered).results().count());
        assertResponsiveShell(rendered);
        assertTrue(rendered.contains("<aside class=\"app-sidebar\" id=\"app-sidebar\">"));
        assertTrue(rendered.contains("<main class=\"app-main\" id=\"main-content\" tabindex=\"0\">"));
        assertTrue(rendered.contains("<section class=\"app-card\" aria-label=\"年度選択\">"));
        assertEquals(1, Pattern.compile("aria-current=\"page\"").matcher(rendered).results().count());
        assertEquals(1, Pattern.compile("class=\"app-nav-link is-active\"").matcher(rendered).results().count());
        assertTrue(Pattern.compile("<a class=\"app-nav-link is-active\" href=\"/mlb/postseason\"\\s+aria-current=\"page\">")
                .matcher(rendered).find());
        assertEquals(List.of("/mlb/standings"), links(rendered, "/mlb/standings"));
        assertTrue(links(rendered, "/mlb").contains("/mlb"));
    }

    @Test
    void emptyPostseasonKeepsYearCardAndSharedLayout() throws Exception {
        // シリーズ0件でも共通部品と年度選択を残し、空のカードやテーブルを作成しないことを確認します。
        when(postseason.getPostseasonSeries(2024)).thenReturn(List.of());
        String rendered = html(page("/mlb/postseason?season=2024"));
        assertSeasonForm(rendered, 2024);
        assertTrue(rendered.contains("ポストシーズンの試合情報がありません。"));
        assertFalse(rendered.contains("class=\"app-card postseason-bracket\""));
        assertFalse(rendered.contains("class=\"app-card postseason-series\""));
        assertFalse(rendered.contains("<table"));
    }

    @SuppressWarnings("unchecked")
    @ParameterizedTest
    @ValueSource(ints = {2022, 2023, 2024, 2025, 2026})
    void recordedPostseasonRendersAllSeriesGamesAndWinnersInCards(int year) throws Exception {
        // 既存の固定JSONをテスト内だけで解析し、正規化済みの全シリーズをThymeleafで描画します。
        var client = mock(java.net.http.HttpClient.class);
        java.net.http.HttpResponse<String> response = mock(java.net.http.HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        try (var input = getClass().getResourceAsStream("/postseason/" + year + ".json")) {
            assertNotNull(input);
            when(response.body()).thenReturn(new String(input.readAllBytes(), StandardCharsets.UTF_8));
        }
        when(client.send(any(java.net.http.HttpRequest.class),
                org.mockito.ArgumentMatchers.<java.net.http.HttpResponse.BodyHandler<String>>any())).thenReturn(response);
        var parsed = new MlbPostseasonService(client, new tools.jackson.databind.json.JsonMapper()).getPostseasonSeries(year);
        when(postseason.getPostseasonSeries(year)).thenReturn(parsed);
        var result = page("/mlb/postseason?season=" + year);
        String rendered = html(result);
        assertSeasonForm(rendered, year);

        // 11カード・7列・年度別試合数・単一の詳細リンク・55シリーズの勝者表示を維持します。
        assertEquals(11, Pattern.compile("class=\"app-card postseason-series\"").matcher(rendered).results().count());
        assertEquals(77, Pattern.compile("<th scope=\"col\"").matcher(rendered).results().count());
        assertEquals(11, Pattern.compile(">日時（JST）</th>").matcher(rendered).results().count());
        assertEquals(11, Pattern.compile("class=\"app-table-scroll\" tabindex=\"0\" role=\"region\"")
                .matcher(rendered).results().count());
        assertTrue(rendered.contains("app-table-center app-sticky-column\">第何戦</th>"));
        var detailLinks = links(rendered, "/mlb/game/");
        assertEquals(java.util.Map.of(2022, 40, 2023, 41, 2024, 43, 2025, 47, 2026, 40).get(year).intValue(), detailLinks.size());
        assertEquals(detailLinks.size(), detailLinks.stream().distinct().count());
        int previous = -1;
        for (var matchup : parsed) {
            String label = matchup.getSeriesDescription() + "：" + matchup.getTeam1Name()
                    + " VS " + matchup.getTeam2Name() + "の試合一覧";
            int position = rendered.indexOf("aria-label=\"" + label + "\"");
            assertTrue(position > previous);
            previous = position;
            assertTrue(rendered.contains("シリーズ勝者：<span>" + matchup.getWinnerTeamName() + "</span>"));
            String record = "<span>" + matchup.getTeam1Name() + "</span>\\s*<span>" + matchup.getTeam1Wins()
                    + "勝</span> VS\\s*<span>" + matchup.getTeam2Name() + "</span>\\s*<span>" + matchup.getTeam2Wins() + "勝</span>";
            assertTrue(Pattern.compile(record).matcher(rendered).find());
            for (var game : matchup.getGames()) {
                assertTrue(detailLinks.contains("/mlb/game/" + game.getGamePk()
                        + "?from=postseason&postseasonSeason=" + year));
            }
        }
        assertEquals(11, parsed.stream().filter(MlbPostseasonSeries::isWinnerConfirmed).count());
        assertFalse(rendered.contains("確認済みの勝数です。"));

        // 各カードの勝者が既存モデルと一致し、接続線が次ラウンドの参加枠を示すことを確認します。
        var bracket = (MlbPostseasonBracket) result.getModelAndView().getModel().get("bracket");
        assertEquals(11, bracket.cards().size());
        assertEquals(11, Pattern.compile("class=\"postseason-match(?: postseason-match-ws)?\"").matcher(rendered).results().count());
        assertEquals(11, Pattern.compile("class=\"postseason-match-team postseason-team-winner\"").matcher(rendered).results().count());
        assertTrue(rendered.contains("<span class=\"app-status app-status-final\">終了</span>"));
        assertTrue(bracket.unplaced().isEmpty());
        assertEquals(10, bracket.connections().size());
        assertEquals(10, Pattern.compile("class=\"postseason-connector\"").matcher(rendered).results().count());
        assertEquals(10, bracket.connections().stream().map(link -> link.source().series()).distinct().count());
        assertEquals(java.util.Map.of("F_1", "D_2", "F_2", "D_1", "D_1", "L_1", "D_2", "L_1", "L_1", "W_1",
                        "F_3", "D_4", "F_4", "D_3", "D_3", "L_2", "D_4", "L_2", "L_2", "W_1"),
                bracket.connections().stream().collect(java.util.stream.Collectors.toMap(
                        link -> link.source().series().getApiSeriesId(), link -> link.target().series().getApiSeriesId())));
        for (var card : bracket.cards()) {
            assertEquals(card.series().getWinnerTeamId(), card.winnerId());
        }
        for (var link : bracket.connections()) {
            var source = link.source().series();
            var target = link.target().series();
            String nextRound = java.util.Map.of("F", "D", "D", "L", "L", "W").get(source.getGameType());
            assertEquals(nextRound, target.getGameType());
            assertEquals("W".equals(nextRound) ? "WS" : source.getLeagueCode(), target.getLeagueCode());
            assertEquals(year, source.getSeason());
            assertEquals(year, target.getSeason());
            assertTrue(source.getWinnerTeamId().equals(target.getTeam1Id())
                    || source.getWinnerTeamId().equals(target.getTeam2Id()));
            assertTrue(rendered.contains("data-from=\"" + source.getApiSeriesId()
                    + "\" data-to=\"" + target.getApiSeriesId() + "\""));
        }
        var worldSeries = parsed.stream().filter(series -> "WS".equals(series.getLeagueCode())).findFirst().orElseThrow();
        assertEquals(worldSeries.getWinnerTeamName(), bracket.championName());
        assertTrue(rendered.contains("class=\"postseason-champion-name\">" + bracket.championName() + "</p>"));
    }

    private void assertOnlyReturn(String html, String label, String url) {
        // 指定した戻るリンクだけが1つ表示され、競合する戻り先がないことを確認します。
        var returns = Pattern.compile("<a[^>]*href=\"([^\"]*)\"[^>]*>(← [^<]*戻る)</a>")
                .matcher(html).results().toList();
        assertEquals(1, returns.size(), html);
        assertTrue(returns.getFirst().group().contains("class=\"app-button app-button-secondary\""));
        assertEquals(label, returns.getFirst().group(2));
        assertEquals(url, returns.getFirst().group(1).replace("&amp;", "&"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/mlb", "/mlb?targetDate="})
    void gameListWithoutDateShowsOnlySearchAndSkipsService(String url) throws Exception {
        // 対象日の未指定と空欄送信では、空の結果カードを表示せず試合取得も呼び出さないことを確認します。
        var result = page(url);
        assertGameListLayout(result, false);
        String rendered = html(result);
        assertFalse(Pattern.compile("name=\"targetDate\"[^>]*value=\"[^\"]+\"").matcher(rendered).find());
        assertFalse(rendered.contains("games-result-summary"));
        assertFalse(rendered.contains("<table"));
        verifyNoInteractions(games);
    }

    @Test
    void gameListExpandsLayoutAndPreservesSearchAndColumns() throws Exception {
        // 固定の試合データでFragment・フォーム・概要・10列と詳細リンクを確認します。
        var result = gameListWithStatus("Final");
        assertGameListLayout(result, true);
        String rendered = html(result);
        assertTrue(rendered.contains("対象日：<span>2025-10-01</span>"));
        assertTrue(rendered.contains("class=\"games-result-count\">1試合</p>"));
        assertTrue(rendered.contains("name=\"targetDate\" value=\"2025-10-01\""));
        assertTrue(rendered.contains("class=\"app-button app-button-primary\">試合情報を検索</button>"));
        assertTrue(rendered.contains("<span class=\"app-status app-status-final\">終了</span>"));
        assertEquals(List.of("日付", "時刻（JST）", "Away", "", "Home", "状態", "球場", "シリーズ", "第何戦", "詳細"),
                Pattern.compile("<th scope=\"col\"[^>]*>([^<]*)</th>")
                        .matcher(rendered).results().map(match -> match.group(1)).toList());
        assertTrue(rendered.contains("<th scope=\"col\" aria-label=\"対戦\" class=\"app-table-center\"></th>"));
        assertTrue(rendered.contains(">VS</td>"));
        assertEquals(10, Pattern.compile("<td(?:\\s[^>]*)?>").matcher(rendered).results().count());
        assertTrue(rendered.contains("class=\"app-table-scroll\" tabindex=\"0\" role=\"region\" aria-label=\"試合情報テーブル\""));
        var detailLinks = links(rendered, "/mlb/game/");
        assertEquals(List.of("/mlb/game/813024?targetDate=2025-10-01"), detailLinks);
        assertOnlyReturn(html(page(detailLinks.getFirst())),
                "← 試合一覧へ戻る", "/mlb?targetDate=2025-10-01");
    }

    @ParameterizedTest
    @CsvSource({
        "Final, 終了, app-status-final",
        "In Progress, 試合中, app-status-live",
        "Scheduled, 開始前, app-status-scheduled",
        "Pre-Game, 開始前, app-status-scheduled",
        "Warmup, 開始準備中, app-status-scheduled",
        "Delayed, 遅延, app-status-delayed",
        "Postponed, 延期, app-status-delayed",
        "Suspended, 中断, app-status-delayed",
        "Cancelled, 中止, app-status-cancelled",
        "Other State, Other State, app-status-unknown",
        ", -, app-status-unknown",
        "'', -, app-status-unknown",
        "'   ', -, app-status-unknown",
        "-, -, app-status-unknown"
    })
    void gameListRendersStatusLabelAndClass(String status, String label, String cssClass) throws Exception {
        // 詳細状態ごとの表示文言と色のクラスを、固定データで生成したHTMLから確認します。
        String rendered = html(gameListWithStatus(status));
        assertTrue(rendered.contains("<span class=\"app-status " + cssClass + "\">" + label + "</span>"));
    }

    @Test
    void gameListEscapesUnknownStatus() throws Exception {
        // 未定義の詳細状態にHTMLタグがあっても、文字列として出力することを確認します。
        String rendered = html(gameListWithStatus("<b>Other State</b>"));
        assertTrue(rendered.contains("<span class=\"app-status app-status-unknown\">&lt;b&gt;Other State&lt;/b&gt;</span>"));
        assertFalse(rendered.contains("<b>Other State</b>"));
    }

    private MvcResult gameListWithStatus(String status) throws Exception {
        // 画面表示用の詳細状態だけを差し替え、同じ対象日と試合IDで一覧を取得します。
        var date = java.time.LocalDate.of(2025, 10, 1);
        when(games.getGames(date)).thenReturn(List.of(new MlbGame(813024,
                "2025-10-01T01:00:00Z", "2025-10-01 10:00:00",
                "Away", "Home", status, "Park", "Series", 1)));
        return page("/mlb?targetDate=2025-10-01");
    }

    @Test
    void emptyGameListKeepsLayoutAndMessage() throws Exception {
        // 試合がない場合も共通部品を表示し、空の表は表示しないことを確認します。
        when(games.getGames(java.time.LocalDate.of(2025, 12, 1))).thenReturn(List.of());
        var result = page("/mlb?targetDate=2025-12-01");
        assertGameListLayout(result, true);
        assertTrue(html(result).contains("対象日：<span>2025-12-01</span>"));
        assertTrue(html(result).contains("class=\"games-result-count\">0試合</p>"));
        assertTrue(Pattern.compile("class=\"app-empty\">\\s*対象日の試合はありません。")
                .matcher(html(result)).find());
        assertFalse(html(result).contains("<table"));
    }

    @Test
    void failedGameListKeepsLayoutAndError() throws Exception {
        // API失敗時にも共通レイアウトとエラーメッセージを表示します。
        when(games.getGames(java.time.LocalDate.of(2025, 10, 1))).thenThrow(new IllegalStateException());
        var result = page("/mlb?targetDate=2025-10-01");
        assertGameListLayout(result, true);
        String rendered = html(result);
        assertTrue(rendered.contains("対象日：<span>2025-10-01</span>"));
        assertTrue(rendered.contains("class=\"app-alert app-alert-error\" role=\"alert\">MLB試合情報の取得に失敗しました。"));
        assertFalse(rendered.contains("games-result-count"));
        assertFalse(rendered.contains("class=\"app-empty\""));
        assertFalse(rendered.contains("<table"));
    }

    private void assertGameListLayout(MvcResult result, boolean showResults) throws Exception {
        // HTMLのvoid要素をXMLとして解析せず、展開後の属性とリンクを確認します。
        String rendered = html(result);
        assertTrue(rendered.contains("<body class=\"app-layout\">"));
        assertTrue(Pattern.compile("<link rel=\"stylesheet\" href=\"/css/layout\\.css\">\\s*"
                + "<link rel=\"stylesheet\" href=\"/css/components\\.css\">\\s*"
                + "<link rel=\"stylesheet\" href=\"/css/pages/games\\.css\">").matcher(rendered).find());
        assertTrue(rendered.contains("<header class=\"app-header\">"));
        assertTrue(rendered.contains(">MLB DATA HUB</span>"));
        assertEquals(3, Pattern.compile("class=\"app-header-news\"").matcher(rendered).results().count());
        assertResponsiveShell(rendered);
        assertTrue(rendered.contains("<aside class=\"app-sidebar\" id=\"app-sidebar\">"));
        assertTrue(rendered.contains("<main class=\"app-main\" id=\"main-content\" tabindex=\"0\">"));
        assertTrue(rendered.contains("<title>MLB 試合一覧</title>"));
        assertTrue(rendered.contains("<h1>MLB 試合一覧</h1>"));
        assertTrue(rendered.contains("<section class=\"app-card\" aria-label=\"日付検索\">"));
        assertTrue(rendered.contains("<form action=\"/mlb\" method=\"get\" class=\"games-search-form\">"));
        assertTrue(rendered.contains("<label for=\"target-date\" class=\"app-form-label\">対象日</label>"));
        assertTrue(rendered.contains("<input type=\"date\" id=\"target-date\" name=\"targetDate\""));
        assertEquals(showResults, rendered.contains("<section class=\"app-card\" aria-label=\"試合情報\">"));
        assertEquals(showResults, rendered.contains("<h2>試合一覧</h2>"));
        assertEquals(showResults ? 2 : 1, Pattern.compile("<section class=\"app-card\"").matcher(rendered).results().count());
        assertEquals(1, Pattern.compile("aria-current=\"page\"").matcher(rendered).results().count());
        assertEquals(1, Pattern.compile("class=\"app-nav-link is-active\"").matcher(rendered).results().count());
        assertTrue(Pattern.compile("<a class=\"app-nav-link is-active\" href=\"/mlb\"\\s+aria-current=\"page\">")
                .matcher(rendered).find());
        assertEquals(List.of("/mlb/standings"), links(rendered, "/mlb/standings"));
        assertEquals(List.of("/mlb/postseason"), links(rendered, "/mlb/postseason"));
        if (showResults && rendered.contains("<table class=\"app-table games-table\">")) {
            assertTrue(rendered.contains("app-table-center app-sticky-column\">日付</th>"));
            assertTrue(Pattern.compile("<td class=\"app-table-center app-sticky-column\">[^<]+</td>")
                    .matcher(rendered).find());
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {2025, 2024})
    void standingsLayoutPreservesYearDivisionsAndRoundTrip(int year) throws Exception {
        // AL・NLの全6地区を用意し、表示順と既存の6列・数値・詳細URLを確認します。
        String[] names = {"ア・リーグ 東地区", "ア・リーグ 中地区", "ア・リーグ 西地区",
                "ナ・リーグ 東地区", "ナ・リーグ 中地区", "ナ・リーグ 西地区"};
        int[] divisionIds = {201, 202, 200, 204, 205, 203};
        var divisions = new java.util.ArrayList<MlbStandingDivision>();
        for (int index = 0; index < names.length; index++) {
            divisions.add(new MlbStandingDivision(index < 3 ? 103 : 104, divisionIds[index], names[index],
                    List.of(new MlbStandingTeam(index == 0 ? 119 : 1000 + index,
                            "Team " + index, 1, 94, 68, ".580", "-"))));
        }
        when(standings.getStandings(year)).thenReturn(divisions);
        String rendered = html(page(year == 2025 ? "/mlb/standings" : "/mlb/standings?season=" + year));
        assertStandingsLayout(rendered);
        assertStandingsYear(rendered, year);
        String[] leagueCards = rendered.split("<section class=\"app-card league\">");
        assertEquals(3, leagueCards.length);
        assertTrue(leagueCards[1].contains(">AMERICAN LEAGUE</h2>"));
        assertTrue(leagueCards[1].contains(">アメリカンリーグ</p>"));
        assertTrue(leagueCards[2].contains(">NATIONAL LEAGUE</h2>"));
        assertTrue(leagueCards[2].contains(">ナショナルリーグ</p>"));
        assertEquals(36, Pattern.compile("<th scope=\"col\"").matcher(rendered).results().count());
        assertEquals(1, Pattern.compile("class=\"standings-legend\"").matcher(rendered).results().count());
        assertTrue(rendered.contains("W：勝利　L：敗戦　PCT：勝率　GB：ゲーム差"));

        // 各リーグに東・中・西のグリッドと、リーグ名を含む表領域が順番に描画されることを確認します。
        for (int league = 1; league <= 2; league++) {
            String card = leagueCards[league];
            assertTrue(Pattern.compile("<div class=\"standings-divisions\">\\s*<section class=\"division\">")
                    .matcher(card).find());
            assertEquals(List.of("東地区", "中地区", "西地区"),
                    Pattern.compile("<h3 class=\"standings-division-title\">([^<]+)</h3>")
                            .matcher(card).results().map(match -> match.group(1)).toList());
            int firstDivision = (league - 1) * 3;
            assertEquals(List.of(names[firstDivision] + "の順位表", names[firstDivision + 1] + "の順位表",
                            names[firstDivision + 2] + "の順位表"),
                    Pattern.compile("class=\"app-table-scroll\" tabindex=\"0\" role=\"region\"\\s+aria-label=\"([^\"]+)\"")
                            .matcher(card).results().map(match -> match.group(1)).toList());
            var tables = Pattern.compile("<table class=\"app-table standings-table\">(.*?)</table>", Pattern.DOTALL)
                    .matcher(card).results().map(match -> match.group(1)).toList();
            assertEquals(3, tables.size());
            for (String table : tables) {
                assertTrue(table.contains("team-name app-sticky-column"));
                assertEquals(List.of("順位", "チーム", "W", "L", "PCT", "GB"),
                        Pattern.compile("<th scope=\"col\"[^>]*>([^<]+)</th>")
                                .matcher(table).results().map(match -> match.group(1)).toList());
            }
        }
        assertTrue(rendered.contains(">94</td>"));
        assertTrue(rendered.contains(">68</td>"));
        assertTrue(rendered.contains(">.580</td>"));
        assertTrue(rendered.contains(">-</td>"));

        // 描画済みのチームURLから選手まで往復し、元の順位表年度を保持することを確認します。
        String teamLink = links(rendered, "/mlb/team/").getFirst();
        assertEquals("/mlb/team/119?season=" + year + "&from=standings", teamLink);
        String team = html(page(teamLink));
        String player = html(page(links(team, "/mlb/player/").getFirst()));
        String backToTeam = links(player, "/mlb/team/").getFirst();
        assertOnlyReturn(player, "← チーム詳細へ戻る", backToTeam);
        assertOnlyReturn(html(page(backToTeam)), "← 順位表へ戻る", "/mlb/standings?season=" + year);
        assertOnlyReturn(rendered, "← 試合一覧へ戻る", "/mlb");
        verify(standings).getStandings(year);
    }

    @Test
    void standingsHighlightsEveryFirstPlaceAndPreservesMissingAndZeroValues() throws Exception {
        // 先頭行の順位を2とし、ゲーム差が0でも1位にはならないことを確認します。
        var teams = List.of(new MlbStandingTeam(120, "Second", 2, 0, null, ".250", "0"),
                new MlbStandingTeam(121, "First A", 1, 90, 70, ".563", "-"),
                new MlbStandingTeam(122, "First B", 1, 90, 70, ".563", "-"),
                new MlbStandingTeam(123, "Unranked", null, null, 0, "-", "-"));
        when(standings.getStandings(2025)).thenReturn(List.of(
                new MlbStandingDivision(103, 201, "ア・リーグ 東地区", teams)));
        String rendered = html(page("/mlb/standings"));

        // 各行の強調、順位、勝敗、勝率、ゲーム差を取得値どおりに表示することを確認します。
        String tbody = Pattern.compile("<tbody>(.*?)</tbody>", Pattern.DOTALL)
                .matcher(rendered).results().findFirst().orElseThrow().group(1);
        var rows = Pattern.compile("<tr([^>]*)>(.*?)</tr>", Pattern.DOTALL).matcher(tbody).results().toList();
        assertEquals(List.of("", " class=\"standings-leader\"", " class=\"standings-leader\"", ""),
                rows.stream().map(row -> row.group(1)).toList());
        assertEquals(List.of(List.of("2", "0", "-", ".250", "0"), List.of("1", "90", "70", ".563", "-"),
                        List.of("1", "90", "70", ".563", "-"), List.of("-", "-", "0", "-", "-")),
                rows.stream().map(row -> Pattern.compile("<td[^>]*>([^<]+)</td>").matcher(row.group(2))
                        .results().map(cell -> cell.group(1)).toList()).toList());
    }

    @Test
    void standingsShowsOnlyReturnedDivisionsAndKeepsUnknownDivisionName() throws Exception {
        // 先頭の西地区を位置で判定せず、未定義IDの場合は受け取った地区名を表示します。
        var team = new MlbStandingTeam(119, "Dodgers", 1, 90, 70, ".563", "-");
        when(standings.getStandings(2025)).thenReturn(List.of(
                new MlbStandingDivision(103, 200, "ア・リーグ 西地区", List.of(team)),
                new MlbStandingDivision(104, 999, "ナ・リーグ 未定義地区", List.of())));
        String rendered = html(page("/mlb/standings"));
        assertEquals(List.of("西地区", "ナ・リーグ 未定義地区"),
                Pattern.compile("<h3 class=\"standings-division-title\">([^<]+)</h3>")
                        .matcher(rendered).results().map(match -> match.group(1)).toList());
        assertEquals(1, Pattern.compile("<table class=\"app-table standings-table\">").matcher(rendered).results().count());
        assertEquals(1, Pattern.compile("class=\"standings-legend\"").matcher(rendered).results().count());
    }

    @Test
    void emptyStandingsKeepsSharedLayoutAndYearCard() throws Exception {
        // 順位情報が0件でも共通部品と年度選択を表示し、空の表を生成しないことを確認します。
        when(standings.getStandings(2025)).thenReturn(List.of());
        String rendered = html(page("/mlb/standings"));
        assertStandingsLayout(rendered);
        assertStandingsYear(rendered, 2025);
        assertTrue(rendered.contains("順位情報がありません。"));
        assertEquals(2, Pattern.compile("class=\"app-card league\"").matcher(rendered).results().count());
        assertFalse(rendered.contains("class=\"standings-legend\""));
        assertFalse(rendered.contains("<table"));
    }

    @Test
    void emptyDivisionKeepsLeagueCardsAndMessage() throws Exception {
        // 地区内が0件でも地区名とメッセージを表示し、リーグカードを維持します。
        when(standings.getStandings(2025)).thenReturn(List.of(
                new MlbStandingDivision(103, 201, "ア・リーグ 東地区", List.of())));
        String rendered = html(page("/mlb/standings"));
        assertStandingsLayout(rendered);
        assertTrue(rendered.contains("この地区の順位情報がありません。"));
        assertTrue(rendered.contains("<h3 class=\"standings-division-title\">東地区</h3>"));
        assertEquals(2, Pattern.compile("class=\"app-card league\"").matcher(rendered).results().count());
        assertFalse(rendered.contains("class=\"standings-legend\""));
        assertFalse(rendered.contains("<table"));
    }

    @Test
    void failedStandingsKeepsLayoutAndSelectedYear() throws Exception {
        // API取得失敗時も年度選択カードと選択年度、既存のalertを維持します。
        when(standings.getStandings(2024)).thenThrow(new IllegalStateException());
        String rendered = html(page("/mlb/standings?season=2024"));
        assertStandingsLayout(rendered);
        assertStandingsYear(rendered, 2024);
        assertTrue(rendered.contains("role=\"alert\">MLBレギュラーシーズン順位情報の取得に失敗しました。"));
        assertTrue(Pattern.compile("</form>\\s*<p class=\"app-alert app-alert-error\" role=\"alert\"")
                .matcher(rendered).find());
        assertFalse(rendered.contains("class=\"app-card league\""));
        assertFalse(rendered.contains("class=\"standings-legend\""));
        assertFalse(rendered.contains("<table"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"1999", "9999", "abc", "2147483648"})
    void invalidStandingsYearKeepsLayoutAndAllowsReselection(String value) throws Exception {
        // 不正な年度ではServiceを呼ばず、共通レイアウト内のフォームから再選択できます。
        String rendered = html(page("/mlb/standings?season=" + value));
        assertStandingsLayout(rendered);
        assertTrue(rendered.contains("role=\"alert\">年度は2000年から"));
        assertFalse(rendered.contains("<table"));
        verifyNoInteractions(standings);

        // 有効な年度へ再選択した後だけ順位情報を取得し、エラーが消えることを確認します。
        when(standings.getStandings(2024)).thenReturn(List.of());
        String reselected = html(page("/mlb/standings?season=2024"));
        assertStandingsLayout(reselected);
        assertStandingsYear(reselected, 2024);
        assertFalse(reselected.contains("role=\"alert\""));
        verify(standings).getStandings(2024);
    }

    private void assertStandingsLayout(String rendered) {
        // 順位表でも共通部品とニュース3行が展開され、選択メニューが1つだけになることを確認します。
        assertTrue(rendered.contains("<body class=\"app-layout\">"));
        assertTrue(Pattern.compile("<link rel=\"stylesheet\" href=\"/css/layout\\.css\">\\s*"
                + "<link rel=\"stylesheet\" href=\"/css/components\\.css\">\\s*"
                + "<link rel=\"stylesheet\" href=\"/css/pages/standings\\.css\">").matcher(rendered).find());
        assertTrue(rendered.contains("<header class=\"app-header\">"));
        assertTrue(rendered.contains(">MLB DATA HUB</span>"));
        assertTrue(rendered.contains(">BASEBALL INFORMATION</span>"));
        assertEquals(3, Pattern.compile("class=\"app-header-news\"").matcher(rendered).results().count());
        assertResponsiveShell(rendered);
        assertTrue(rendered.contains("<aside class=\"app-sidebar\" id=\"app-sidebar\">"));
        assertTrue(rendered.contains("<main class=\"app-main\" id=\"main-content\" tabindex=\"0\">"));
        assertEquals(1, Pattern.compile("aria-current=\"page\"").matcher(rendered).results().count());
        assertEquals(1, Pattern.compile("class=\"app-nav-link is-active\"").matcher(rendered).results().count());
        assertTrue(Pattern.compile("<a class=\"app-nav-link is-active\" href=\"/mlb/standings\"\\s+aria-current=\"page\">")
                .matcher(rendered).find());
        assertTrue(rendered.contains("<section class=\"app-card\" aria-label=\"年度選択\">"));
        assertTrue(rendered.contains("<title>MLB レギュラーシーズン順位表</title>"));
        assertTrue(rendered.contains("<h1>MLB レギュラーシーズン順位表</h1>"));
        assertTrue(rendered.contains("<form method=\"get\" action=\"/mlb/standings\" class=\"standings-search-form\">"));
        assertTrue(rendered.contains("<select id=\"season\" name=\"season\" class=\"app-select\">"));
        assertTrue(rendered.contains("<button type=\"submit\" class=\"app-button app-button-primary\">表示</button>"));
        assertTrue(links(rendered, "/mlb").contains("/mlb"));
        assertEquals(List.of("/mlb/postseason"), links(rendered, "/mlb/postseason"));
    }

    private void assertResponsiveShell(String rendered) {
        // 全画面で共通JavaScript、開閉ボタン、対象ID、ニュース、既存メニューを維持します。
        assertTrue(rendered.contains("<script src=\"/js/layout.js\" defer></script>"));
        assertTrue(rendered.contains("class=\"app-menu-toggle\" aria-label=\"メニューを開く\" aria-controls=\"app-sidebar\""));
        assertTrue(rendered.contains("class=\"app-news-toggle\" aria-controls=\"app-news-list\""));
        assertTrue(rendered.contains("id=\"app-news-list\""));
        assertTrue(rendered.contains("aria-expanded=\"false\" hidden"));
        assertTrue(rendered.contains("aria-controls=\"app-news-list\" aria-expanded=\"false\" hidden"));
        assertEquals(1, Pattern.compile("id=\"app-sidebar\"").matcher(rendered).results().count());
        String sidebar = Pattern.compile("<aside class=\"app-sidebar\" id=\"app-sidebar\">.*?</aside>", Pattern.DOTALL)
                .matcher(rendered).results().findFirst().orElseThrow().group();
        assertEquals(List.of("/mlb", "/mlb/standings", "/mlb/postseason", "/mlb/teams", "/mlb/players",
                "/mlb/rankings/hitting", "/mlb/rankings/pitching", "/mlb/comparisons/hitting", "/mlb/comparisons/pitching"),
                links(sidebar, "/mlb"));
    }

    private void assertStandingsYear(String rendered, int year) {
        // 日本時間の現在年から2000年までを降順に表示し、指定年度だけが選択されることを確認します。
        int currentYear = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Tokyo")).getYear();
        var options = Pattern.compile("<option([^>]*)>([^<]*)</option>").matcher(rendered).results().toList();
        assertEquals(java.util.stream.IntStream.iterate(currentYear, value -> value >= 2000, value -> value - 1)
                .mapToObj(String::valueOf).toList(), options.stream().map(option -> option.group(2)).toList());
        var selected = options.stream().filter(option -> option.group(1).contains("selected=\"selected\"")).toList();
        assertEquals(1, selected.size());
        assertTrue(selected.getFirst().group(1).contains("value=\"" + year + "\""));
        assertTrue(rendered.contains("<span>" + year + "</span>年シーズン"));
    }
}
