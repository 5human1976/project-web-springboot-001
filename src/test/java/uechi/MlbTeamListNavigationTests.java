package uechi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.regex.Pattern;

import uechi.assets.AssetReference;
import uechi.assets.MlbAssetModelAssembler;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * 【ソースファイル名】
 * MlbTeamListNavigationTests.java
 *
 * 【概要】
 * チーム一覧からチーム・選手詳細を往復する際の検索条件と戻り先を検証します。
 * Thymeleafの実際のHTMLを生成し、年度変更、API失敗、コンテキストパスも確認します。
 *
 * 【作成日】2026-12-07
 * 【最終更新日】2026-12-07
 *
 * @author masa
 * @version 1.0
 */
@WebMvcTest(MlbController.class)
class MlbTeamListNavigationTests {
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
    void prepareTeamAndPlayer() {
        // 画像未登録時の共通ヘッダー表示を既定状態として用意します。
        when(assetAssembler.mlbLogo()).thenReturn(new AssetReference(null, "", false));
        // チームと選手の画面遷移に必要なプロフィールと1選手分のロスターを用意します。
        when(teams.getTeamProfile(119)).thenReturn(
                new MlbTeamProfile(119, "Los Angeles Dodgers", "LAD", "NL", "West", "Dodger Stadium"));
        when(teams.getTeamRoster(anyLong(), anyInt()))
                .thenReturn(List.of(new MlbTeamRosterPlayer(10L, "Sample Player", "1", "OF")));
        when(players.getPlayerProfile(anyLong())).thenReturn(mock(MlbPlayerProfile.class));
        when(players.getPlayerHittingYearByYear(anyLong())).thenReturn(List.of());
        when(players.getPlayerPitchingYearByYear(anyLong())).thenReturn(List.of());
    }

    @ParameterizedTest
    @CsvSource(value = {
            "all,all,all,all",
            "NL,west,NL,west",
            "AL,central,AL,central",
            "AL,<null>,AL,all",
            "<null>,east,all,east",
            "invalid,north,all,all"
    }, nullValues = "<null>")
    void teamReturnUsesValidatedTeamListFilters(String requestedLeague, String requestedDivision,
            String expectedLeague, String expectedDivision) throws Exception {
        // 一覧から受け取った有効・欠損・不正条件を検証して戻り先へ設定します。
        String query = "?from=teams";
        if (requestedLeague != null) {
            query += "&league=" + requestedLeague;
        }
        if (requestedDivision != null) {
            query += "&division=" + requestedDivision;
        }

        // Thymeleafがチーム詳細の単一戻りリンクと検索条件を生成することを確認します。
        String rendered = html(page("/mlb/team/119" + query));
        String expectedReturn = "/mlb/teams?league=" + expectedLeague + "&division=" + expectedDivision;
        assertOnlyReturn(rendered, "← チーム一覧へ戻る", expectedReturn);
        assertTrue(rendered.contains("class=\"app-nav-link is-active\" href=\"/mlb/teams\""));
        assertTrue(rendered.contains("name=\"league\" value=\"" + expectedLeague + "\""));
        assertTrue(rendered.contains("name=\"division\" value=\"" + expectedDivision + "\""));
    }

    @Test
    void rosterYearAndPlayerRoundTripKeepTeamListFilters() throws Exception {
        // ロスター年度を変えても一覧の絞り込み条件をフォームに保持します。
        String changedRoster = html(page(
                "/mlb/team/119?from=teams&league=NL&division=west&season=2024"));
        assertTrue(changedRoster.contains("value=\"2024\" step=\"1\" required"));
        assertTrue(changedRoster.contains("name=\"from\" value=\"teams\""));
        assertTrue(changedRoster.contains("name=\"league\" value=\"NL\""));
        assertTrue(changedRoster.contains("name=\"division\" value=\"west\""));

        // 選手リンクと選手からのチーム詳細リンクの双方に年度と検索条件を含めます。
        String playerLink = links(changedRoster, "/mlb/player/").getFirst();
        assertTrue(playerLink.contains("teamId=119&season=2024&from=teams&league=NL&division=west"));
        String player = html(page(playerLink));
        String teamLink = links(player, "/mlb/team/").getFirst();
        assertTrue(teamLink.contains("season=2024&from=teams&league=NL&division=west"));
        assertOnlyReturn(player, "← チーム詳細へ戻る", teamLink);
        assertTrue(player.contains("class=\"app-nav-link is-active\" href=\"/mlb/teams\""));

        // チーム詳細から元のリーグ・地区条件に復帰できることを確認します。
        String returnedTeam = html(page(teamLink));
        assertTrue(returnedTeam.contains("value=\"2024\" step=\"1\" required"));
        assertOnlyReturn(returnedTeam, "← チーム一覧へ戻る", "/mlb/teams?league=NL&division=west");
    }

    @Test
    void teamListReturnHasPriorityAndApiFailuresKeepNavigation() throws Exception {
        // 他の遷移情報が同居してもチーム一覧を優先し、戻りリンクを1つだけ表示します。
        String prioritized = html(page("/mlb/team/119?from=teams&league=NL&division=west"
                + "&gamePk=813024&targetDate=2025-10-01"));
        assertOnlyReturn(prioritized, "← チーム一覧へ戻る", "/mlb/teams?league=NL&division=west");

        // チームAPIに失敗しても、一覧へ戻る条件を残します。
        when(teams.getTeamProfile(119)).thenThrow(new IllegalStateException("profile failure"));
        when(teams.getTeamRoster(119, 2024)).thenThrow(new IllegalStateException("roster failure"));
        String failedTeam = html(page(
                "/mlb/team/119?from=teams&league=AL&division=central&season=2024"));
        assertTrue(failedTeam.contains("チーム基本情報の取得に失敗しました。"));
        assertTrue(failedTeam.contains("年度別選手一覧の取得に失敗しました。"));
        assertOnlyReturn(failedTeam, "← チーム一覧へ戻る", "/mlb/teams?league=AL&division=central");

        // 選手API失敗後も選手画面からチームを経由して一覧へ戻れます。
        when(players.getPlayerProfile(10)).thenThrow(new IllegalStateException("player failure"));
        String failedPlayer = html(page("/mlb/player/10?teamId=119&season=2024&from=teams"
                + "&league=AL&division=central"));
        assertTrue(failedPlayer.contains("MLB選手プロフィールの取得に失敗しました。"));
        String teamLink = links(failedPlayer, "/mlb/team/").getFirst();
        assertOnlyReturn(failedPlayer, "← チーム詳細へ戻る", teamLink);
        assertOnlyReturn(html(page(teamLink)), "← チーム一覧へ戻る",
                "/mlb/teams?league=AL&division=central");
    }

    @Test
    void teamListLinksHonorContextPathAndWorkAsServerRenderedAnchors() throws Exception {
        // コンテキストパス付き要求でも一覧リンクと選手リンクをサーバー側で生成します。
        MvcResult result = mvc.perform(get("/portal/mlb/team/119?from=teams&league=NL&division=west")
                        .contextPath("/portal"))
                .andExpect(status().isOk()).andReturn();
        String rendered = html(result);
        assertTrue(rendered.contains("href=\"/portal/mlb/teams?league=NL&amp;division=west\""));
        assertTrue(rendered.contains("href=\"/portal/mlb/player/10?"));
        assertTrue(rendered.contains("action=\"/portal/mlb/team/119\""));
        assertFalse(rendered.contains("href=\"/mlb/teams?league=NL&amp;division=west\""));
    }

    private MvcResult page(String url) throws Exception {
        // Spring MVCとThymeleafを通じて詳細ページをレンダリングします。
        return mvc.perform(get(url)).andExpect(status().isOk()).andReturn();
    }

    private String html(MvcResult result) throws Exception {
        // HTML応答本文をUTF-8で読み取ります。
        return result.getResponse().getContentAsString();
    }

    private List<String> links(String rendered, String prefix) {
        // 指定したURLプレフィックスで始まるアンカーの遷移先を抽出します。
        return Pattern.compile("<a[^>]*href=\"(" + Pattern.quote(prefix) + "[^\"]*)\"[^>]*>")
                .matcher(rendered).results()
                .map(match -> match.group(1).replace("&amp;", "&")).toList();
    }

    private void assertOnlyReturn(String rendered, String label, String expectedUrl) {
        // 表示される戻りリンクが指定した一件だけであることを確認します。
        var returns = Pattern.compile("<a[^>]*href=\"([^\"]*)\"[^>]*>(← [^<]*戻る)</a>")
                .matcher(rendered).results().toList();
        assertEquals(1, returns.size(), rendered);
        assertEquals(label, returns.getFirst().group(2));
        assertEquals(expectedUrl, returns.getFirst().group(1).replace("&amp;", "&"));
    }
}
