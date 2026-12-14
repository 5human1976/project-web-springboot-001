package uechi;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.util.ArrayList;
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
 * MlbTeamsPageTests.java
 *
 * 【概要】
 * チーム一覧のThymeleaf描画、地区順、球団カード、検索条件と共通メニューを確認します。
 * 固定データを使用して画面テンプレートを実際にレンダリングします。
 *
 * 【作成日】2026-12-07
 * 【最終更新日】2026-12-14
 *
 * @author masa
 * @version 1.0
 */
@WebMvcTest(MlbController.class)
class MlbTeamsPageTests {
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
    void prepareTeams() {
        // 画像未登録時の共通ヘッダー表示を既定状態として用意します。
        when(assetAssembler.mlbLogo()).thenReturn(new AssetReference(null, "", false));
        // 6地区に5球団ずつ分類できる2026年の30球団fixtureを用意します。
        List<MlbTeamSummary> summaries = new ArrayList<>();
        int[] leagueIds = {103, 103, 103, 104, 104, 104};
        int[] divisionIds = {200, 202, 201, 203, 205, 204};
        for (int group = 0; group < leagueIds.length; group++) {
            for (int club = 1; club <= 5; club++) {
                long teamId = 100L + group * 10 + club;
                String name = "Club " + group + " " + club;
                summaries.add(new MlbTeamSummary(teamId, name, "Team " + club, name,
                        "T" + club, leagueIds[group], group < 3 ? "American League" : "National League",
                        divisionIds[group], "Division", "Ballpark", "City", 2026, true));
            }
        }
        when(teams.getTeams()).thenReturn(List.copyOf(summaries));
    }

    @Test
    void rendersSharedLayoutLeagueOrderAndThirtyTeamCards() throws Exception {
        // 共通レイアウト内にAL、NLの順で30件すべてのカードを描画します。
        MvcResult result = mvc.perform(get("/mlb/teams"))
                .andExpect(status().isOk())
                .andExpect(view().name("mlb-teams"))
                .andExpect(model().attribute("teamCount", 30))
                .andExpect(model().attribute("season", 2026))
                .andReturn();
        String html = result.getResponse().getContentAsString();

        assertEquals(30, Pattern.compile("data-team-card=\"true\"").matcher(html).results().count());
        assertTrue(html.contains("id=\"visible-team-count\">30</strong>"));
        assertTrue(html.contains("id=\"total-team-count\">30</span>"));
        assertTrue(html.indexOf("アメリカンリーグ") < html.indexOf("ナショナルリーグ"));
        assertEquals(List.of("西地区", "中地区", "東地区", "西地区", "中地区", "東地区"),
                Pattern.compile("<h3[^>]*>([^<]+)</h3>").matcher(html).results()
                        .map(match -> match.group(1)).toList());
        assertTrue(html.contains("href=\"/mlb/team/101?from=teams&amp;league=all&amp;division=all\""));
        assertTrue(html.contains("/css/team-colors.css"));
        assertTrue(html.contains("/css/pages/team-list.css"));
        assertTrue(html.contains("/js/team-list.js"));
        assertTrue(html.contains("aria-current=\"page\">チーム一覧</a>"));
        verify(teams, times(1)).getTeams();
    }

    @Test
    void rendersThirtyLogosOncePerTeamAndKeepsMissingTeamMark() throws Exception {
        // 30球団に異なるURLを設定し、フィルター対象外のカードも含めて各球団を一度だけ参照します。
        when(assetAssembler.teamLogo(anyLong())).thenAnswer(call ->
                new AssetReference("/assets/images/teams/" + call.getArgument(0) + "/logos/alt/primary.png", "", true));
        String html = mvc.perform(get("/portal/mlb/teams").contextPath("/portal").param("league", "AL"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertEquals(30, Pattern.compile("class=\"team-logo team-logo-list\"").matcher(html).results().count());
        assertFalse(html.contains("class=\"team-card-mark\""));
        verify(assetAssembler, times(30)).teamLogo(anyLong());
        for (int group = 0; group < 6; group++) {
            for (int club = 1; club <= 5; club++) {
                // カードごとの球団IDでコンテキストパス付きの画像URLを確認します。
                long id = 100L + group * 10 + club;
                verify(assetAssembler).teamLogo(id);
                assertTrue(html.contains("src=\"/portal/assets/images/teams/" + id + "/logos/alt/primary.png\""));
            }
        }

        // 1球団だけ未登録にし、球団名と略称の表示を維持します。
        when(assetAssembler.teamLogo(101L)).thenReturn(new AssetReference(null, "", false));
        String mixed = mvc.perform(get("/mlb/teams")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertEquals(29, Pattern.compile("class=\"team-logo team-logo-list\"").matcher(mixed).results().count());
        assertTrue(mixed.contains(">T1</span>"));
        assertTrue(mixed.contains(">Club 0 1</span>"));
        assertFalse(mixed.contains("/assets/images/teams/101/"));
    }

    @Test
    void rendersInitialFilterWithoutRemovingOtherCardsFromHtml() throws Exception {
        // URL条件を初期選択へ反映し、条件外カードをHTMLに残したまま地区を隠します。
        String html = mvc.perform(get("/mlb/teams").param("league", "NL").param("division", "west"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("selectedLeague", "NL"))
                .andExpect(model().attribute("selectedDivision", "west"))
                .andReturn().getResponse().getContentAsString();

        assertTrue(html.contains("value=\"NL\" selected"));
        assertTrue(html.contains("value=\"west\" selected"));
        assertEquals(30, Pattern.compile("data-team-card=\"true\"").matcher(html).results().count());
        assertTrue(html.contains("id=\"visible-team-count\">5</strong>"));
        assertTrue(html.contains("href=\"/mlb/team/131?from=teams&amp;league=NL&amp;division=west\""));
        assertFalse(html.contains("id=\"team-filter-empty\""));
        verify(teams, times(1)).getTeams();
    }

    @ParameterizedTest
    @CsvSource({"all,all,30", "AL,all,15", "NL,all,15", "all,west,10",
            "all,central,10", "all,east,10", "NL,west,5", "AL,central,5", "AL,east,5"})
    void rendersExpectedVisibleCountForInitialFilters(String league, String division, int expectedCount)
            throws Exception {
        // JavaScript無効時の初期HTMLでもリーグ・地区AND条件の件数を表示します。
        String html = mvc.perform(get("/mlb/teams").param("league", league).param("division", division))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertTrue(html.contains("id=\"visible-team-count\">" + expectedCount + "</strong>"));
    }

    @Test
    void showsUnknownTeamsOnlyWhenNoFilterIsSelected() throws Exception {
        // 分類不明球団を全件表示では残し、既知の分類に絞った際は除外します。
        doReturn(List.of(new MlbTeamSummary(999, "Unknown Club", "Unknown", "Unknown", "UNK",
                999, "Unknown League", 998, "Unknown Division", "Park", "City", 2026, true)))
                .when(teams).getTeams();
        String allHtml = mvc.perform(get("/mlb/teams"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertTrue(allHtml.contains("id=\"unknown-heading\">分類不明</h2>"));
        assertTrue(allHtml.contains("data-team-id=\"999\""));

        String filteredHtml = mvc.perform(get("/mlb/teams").param("league", "AL"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertTrue(filteredHtml.contains("data-team-id=\"999\""));
        assertTrue(filteredHtml.contains("class=\"app-card team-league team-unknown\""
                + " aria-labelledby=\"unknown-heading\" hidden=\"hidden\""));
    }

    @Test
    void rendersApiFailureAndEmptyResponseAsDifferentStates() throws Exception {
        // API失敗時はエラー、空配列は正常な空状態として個別に描画します。
        when(teams.getTeams()).thenThrow(new IllegalStateException("network"));
        String failureHtml = mvc.perform(get("/mlb/teams").param("league", "AL").param("division", "east"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("selectedLeague", "AL"))
                .andExpect(model().attributeExists("errorMessage"))
                .andReturn().getResponse().getContentAsString();
        assertTrue(failureHtml.contains("MLB球団一覧の取得に失敗しました。"));
        assertFalse(failureHtml.contains("球団情報がありません"));

        doReturn(List.of()).when(teams).getTeams();
        MvcResult emptyResult = mvc.perform(get("/mlb/teams"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("teamCount", 0))
                .andReturn();
        assertNull(emptyResult.getModelAndView().getModel().get("season"));
        String emptyHtml = emptyResult.getResponse().getContentAsString();
        assertTrue(emptyHtml.contains("球団情報がありません。"));
        assertFalse(emptyHtml.contains("MLB球団一覧の取得に失敗しました。"));
    }
}
