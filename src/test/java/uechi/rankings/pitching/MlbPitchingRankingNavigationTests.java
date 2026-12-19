package uechi.rankings.pitching;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import tools.jackson.databind.json.JsonMapper;
import uechi.MlbController;
import uechi.MlbGameService;
import uechi.MlbPlayerProfile;
import uechi.MlbPlayerService;
import uechi.MlbPostseasonService;
import uechi.MlbStandingsService;
import uechi.MlbTeamService;
import uechi.assets.AssetReference;
import uechi.assets.MlbAssetModelAssembler;
import uechi.rankings.pitching.MlbPitchingRankingCache.Result;
import uechi.rankings.pitching.MlbPitchingRankingCache.State;
import uechi.rankings.pitching.MlbPitchingSeasonData.GameType;
import uechi.rankings.pitching.MlbPitchingSeasonData.Key;

/**
 * 【ソースファイル名】
 * MlbPitchingRankingNavigationTests.java
 *
 * 【概要】
 * 表示中の球団ロゴの参照範囲と、選手詳細を経由したランキング条件の復元を検証します。
 *
 * 【作成日】2026-12-19
 * 【最終更新日】2026-12-19
 *
 * @author masa
 * @version 1.0
 */
@WebMvcTest({MlbPitchingRankingController.class, MlbController.class})
class MlbPitchingRankingNavigationTests {
    private static final String URL = "/hub/mlb/rankings/pitching";
    private static final String DETAIL = "/hub/mlb/player/";
    private static final String LOGO = "/assets/images/teams/119/logos/alternate/primary.png";

    @Autowired MockMvc mvc;
    @MockitoBean MlbPitchingRankingService rankings;
    @MockitoBean MlbPitchingRankingCache cache;
    @MockitoBean MlbAssetModelAssembler assets;
    @MockitoBean MlbGameService games;
    @MockitoBean MlbPlayerService profiles;
    @MockitoBean MlbPostseasonService playoffs;
    @MockitoBean MlbStandingsService standings;
    @MockitoBean MlbTeamService teams;

    @BeforeEach
    void setUp() {
        // 先頭25人に登録済み、旧名称、未登録の球団を配置し、次ページにだけ別球団を追加します。
        var current = new MlbPitchingTeamMembership(119, "Los Angeles Dodgers", "LAD", 104, 203, true);
        var old = new MlbPitchingTeamMembership(133, "Oakland Athletics", "OAK", 103, 200, false);
        var missing = new MlbPitchingTeamMembership(111, "Boston Red Sox", "BOS", 103, 201, true);
        var next = new MlbPitchingTeamMembership(121, "New York Mets", "NYM", 104, 204, true);
        // 最低投球回の端数を含め、IPとOUTの一致する合算成績を用意します。
        var stat = new JsonMapper().readTree(MlbPitchingRankingApiServiceTests.STAT);
        var sample = (tools.jackson.databind.node.ObjectNode) stat;
        sample.put("outs", 301);
        sample.put("inningsPitched", "100.1");
        var stats = MlbPitchingStats.parse(sample);
        var players = new ArrayList<MlbPitchingRankingItem>();
        for (int i = 1; i <= 26; i++) {
            players.add(new MlbPitchingRankingItem(i, "Player " + i, "山田 太郎 +&%#?", 26, "TWP", "L", "S", "Japan",
                    i == 26 ? List.of(current, next) : List.of(current, old, missing), true, stats));
        }
        var key = new Key(2025, GameType.P);
        var data = new MlbPitchingSeasonData(key, Instant.EPOCH, 2026, players,
                Map.of(119L, current, 133L, old, 111L, missing, 121L, next), List.of());
        var result = new Result(State.FRESH, data, null, null);
        when(cache.currentYear()).thenReturn(2026);
        when(cache.peek(key)).thenReturn(result);
        when(rankings.load(2025, GameType.P, false, false)).thenReturn(result);
        var ids = players.stream().map(MlbPitchingRankingItem::playerId).collect(java.util.stream.Collectors.toSet());
        when(rankings.load(2025, GameType.P, false, true)).thenReturn(new Result(State.FRESH, data, ids, null));
        when(assets.teamLogo(119)).thenReturn(new AssetReference(LOGO, "", true));
        when(assets.teamLogo(111)).thenReturn(new AssetReference(null, "", false));
    }

    private String page(String url) throws Exception {
        // WARのコンテキストパスを含むリンクをそのままたどります。
        return mvc.perform(get(URI.create(url)).contextPath("/hub")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    private String link(String html, String prefix) {
        // HTMLの属性値をブラウザーが送信するURLに戻します。
        var matcher = Pattern.compile("href=\"(" + Pattern.quote(prefix) + "[^\"]*)\"").matcher(html);
        assertTrue(matcher.find(), prefix);
        return matcher.group(1).replace("&amp;", "&");
    }

    @Test
    void limitsLogosToVisibleEligibleClubs() throws Exception {
        // 同じ球団の参照回数と、球団欄にリンクが生成されないことを確認します。
        String html = page(URL + "?season=2025&gameType=P&size=25");
        verify(assets).teamLogo(119);
        verify(assets).teamLogo(111);
        verify(assets, times(2)).teamLogo(anyLong());
        String body = html.split("<tbody>")[1].split("</tbody>")[0];
        assertEquals(25, body.split("class=\"team-logo team-logo-table\"").length - 1);
        assertEquals(25, body.split("<img ").length - 1);
        assertEquals(25, body.split("<a ").length - 1);
        assertTrue(body.contains("src=\"/hub" + LOGO + "\" alt=\"\""));
        assertTrue(body.contains("OAK") && body.contains("Oakland Athletics"));
        assertTrue(body.contains("BOS") && body.contains("Boston Red Sox"));
        assertTrue(body.contains("LAD") && body.contains("Los Angeles Dodgers"));
        assertFalse(body.contains("/mlb/team") || body.contains("NYM"));
        String name = body.split("</a>")[0];
        assertTrue(name.contains("Player 1<") && name.contains("山田 太郎"));
        assertTrue(link(body, DETAIL).contains("pitchSort=era"));
    }

    @Test
    void roundTripsAllTwentyConditionsAndCorrectedPage() throws Exception {
        // 検索名に含まれる日本語、空白、区切り文字が一度だけ復号されることを検証します。
        String query = "season=2025&gameType=P&name=" + org.springframework.web.util.UriUtils.encode(
                "山田 太郎 +&%#?", java.nio.charset.StandardCharsets.UTF_8)
                + "&league=NL&division=203&teamId=119&position=TWP&role=both&throwSide=S&minAge=26&maxAge=26&batSide=L"
                + "&country=code%3AJapan&qualification=custom&minIP=100.1&minGames=7&sort=whip&direction=asc&size=25";
        String html = page(URL + "?" + query + "&page=999");
        String detail = link(html, DETAIL + "26?");
        assertEquals(21, URI.create(detail).getRawQuery().split("&").length);
        assertTrue(detail.contains("from=pitching") && detail.contains("pitchTeamId=119") && detail.contains("pitchPage=2"));
        assertFalse(detail.contains("&teamId=") || detail.contains("&list"));
        when(profiles.getPlayerProfile(26)).thenReturn(new MlbPlayerProfile(26, "Player 26", "17", "Dodgers",
                "TWP", "L", "S", "-", 26, "-", 193, 95, "-", 119L));
        String rendered = page(detail);
        assertTrue(rendered.contains("Player 26") && rendered.contains("投手成績ランキングへ戻る"));
        assertFalse(rendered.contains("チーム詳細へ戻る") || rendered.contains("選手一覧へ戻る"));
        assertTrue(rendered.contains("class=\"app-nav-link is-active\" href=\"" + URL + "\""));
        assertFalse(detail.contains("&hit"));
        String back = link(rendered, URL + "?");
        assertEquals(URL + "?" + query + "&page=2", back);
        assertTrue(page(back).contains("26人中 26～26人"));
    }

    @Test
    void returnsOnDetailFailure() throws Exception {
        // 選手プロフィールと成績が取得できなくても元のランキングを復元します。
        when(profiles.getPlayerProfile(1)).thenThrow(new IllegalStateException());
        when(profiles.getPlayerHittingYearByYear(1)).thenThrow(new IllegalStateException());
        when(profiles.getPlayerPitchingYearByYear(1)).thenThrow(new IllegalStateException());
        String detail = link(page(URL + "?season=2025&gameType=P&size=25"), DETAIL + "1?");
        String html = page(detail);
        assertTrue(html.contains("取得に失敗") && html.contains("投手成績ランキングへ戻る"));
        String back = link(html, URL + "?");
        assertTrue(back.contains("sort=era") && back.contains("size=25") && back.contains("page=1"));
        assertFalse(html.contains("試合一覧へ戻る"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"pitchSeason=1999", "pitchSeason=2025&pitchSeason=2024", "pitchPage=1",
            "pitchSeason=2025&pitchGameType=X", "pitchSeason=2025&pitchSort=bad", "pitchSeason=2025&pitchPage=0",
            "pitchSeason=2025&listPage=2", "pitchSeason=2025&pitchReturnUrl=https://example.org",
            "pitchSeason=2025&pitchGameType=P&pitchTeamId=119&pitchLeague=AL", "pitchSeason=2025&pitchGameType=P&pitchTeamId=999",
            "pitchSeason=2025&hitTeamId=119", "pitchSeason=2025&pitchRole=bad", "pitchSeason=2025&pitchThrowSide=X",
            "pitchSeason=2025&pitchQualification=custom&pitchMinIP=100.3", "pitchSeason=2025&returnUrl=https://example.org",
            "pitchSeason=2025&teamId=119", "pitchSeason=2025&from=players"})
    void rejectsInvalidReturn(String params) throws Exception {
        // 不正な条件や他の復帰経路の混入時は固定の内部パスだけを使用します。
        String html = page(DETAIL + "1?from=pitching&" + params);
        assertTrue(html.contains("href=\"" + URL + "\" class=\"app-button app-button-secondary\">← 投手成績ランキングへ戻る"));
        assertFalse(html.contains("チーム詳細へ戻る") || html.contains("選手一覧へ戻る"));
    }
}
