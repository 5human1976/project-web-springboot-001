package uechi.rankings.hitting;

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
import uechi.rankings.hitting.MlbHittingRankingCache.Result;
import uechi.rankings.hitting.MlbHittingRankingCache.State;
import uechi.rankings.hitting.MlbHittingSeasonData.GameType;
import uechi.rankings.hitting.MlbHittingSeasonData.Key;

/**
 * 【ソースファイル名】
 * MlbHittingRankingNavigationTests.java
 *
 * 【概要】
 * 表示中の球団ロゴの参照範囲と、選手詳細を経由したランキング条件の復元を検証します。
 *
 * 【作成日】2026-12-17
 * 【最終更新日】2026-12-17
 *
 * @author masa
 * @version 1.0
 */
@WebMvcTest({MlbHittingRankingController.class, MlbController.class})
class MlbHittingRankingNavigationTests {
    private static final String URL = "/hub/mlb/rankings/hitting";
    private static final String DETAIL = "/hub/mlb/player/";
    private static final String LOGO = "/assets/images/teams/119/logos/alternate/primary.png";

    @Autowired MockMvc mvc;
    @MockitoBean MlbHittingRankingService rankings;
    @MockitoBean MlbHittingRankingCache cache;
    @MockitoBean MlbAssetModelAssembler assets;
    @MockitoBean MlbGameService games;
    @MockitoBean MlbPlayerService profiles;
    @MockitoBean MlbPostseasonService playoffs;
    @MockitoBean MlbStandingsService standings;
    @MockitoBean MlbTeamService teams;

    @BeforeEach
    void setUp() {
        // 先頭25人に登録済み、旧名称、未登録の球団を配置し、次ページにだけ別球団を追加します。
        var current = new MlbHittingTeamMembership(119, "Los Angeles Dodgers", "LAD", 104, 203, true);
        var old = new MlbHittingTeamMembership(133, "Oakland Athletics", "OAK", 103, 200, false);
        var missing = new MlbHittingTeamMembership(111, "Boston Red Sox", "BOS", 103, 201, true);
        var next = new MlbHittingTeamMembership(121, "New York Mets", "NYM", 104, 204, true);
        var stats = MlbHittingStats.parse(new JsonMapper().readTree(MlbHittingRankingApiServiceTests.STAT));
        var players = new ArrayList<MlbHittingRankingItem>();
        for (int i = 1; i <= 26; i++) {
            players.add(new MlbHittingRankingItem(i, "Player " + i, "山田 太郎 +&%#?", 26, "DH", "L", "Japan",
                    i == 26 ? List.of(current, next) : List.of(current, old, missing), true, stats));
        }
        var key = new Key(2025, GameType.P);
        var data = new MlbHittingSeasonData(key, Instant.EPOCH, 2026, players,
                Map.of(119L, current, 133L, old, 111L, missing, 121L, next), List.of());
        var result = new Result(State.FRESH, data, null, null);
        when(cache.currentYear()).thenReturn(2026);
        when(cache.peek(key)).thenReturn(result);
        when(rankings.load(2025, GameType.P, false, false)).thenReturn(result);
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
        assertTrue(link(body, DETAIL).contains("hitSort=hr"));
    }

    @Test
    void roundTripsAllEighteenConditionsAndCorrectedPage() throws Exception {
        // 検索名に含まれる日本語、空白、区切り文字が一度だけ復号されることを検証します。
        String query = "season=2025&gameType=P&name=" + org.springframework.web.util.UriUtils.encode(
                "山田 太郎 +&%#?", java.nio.charset.StandardCharsets.UTF_8)
                + "&league=NL&division=203&teamId=119&position=DH&minAge=26&maxAge=26&batSide=L"
                + "&country=code%3AJapan&qualification=custom&minPA=15&minGames=7&sort=ops&direction=asc&size=25";
        String html = page(URL + "?" + query + "&page=999");
        String detail = link(html, DETAIL + "26?");
        assertEquals(19, URI.create(detail).getRawQuery().split("&").length);
        assertTrue(detail.contains("from=hitting") && detail.contains("hitTeamId=119") && detail.contains("hitPage=2"));
        assertFalse(detail.contains("&teamId=") || detail.contains("&list"));
        when(profiles.getPlayerProfile(26)).thenReturn(new MlbPlayerProfile(26, "Player 26", "17", "Dodgers",
                "DH", "L", "R", "-", 26, "-", 193, 95, "-", 119L));
        String rendered = page(detail);
        assertTrue(rendered.contains("Player 26") && rendered.contains("打撃成績ランキングへ戻る"));
        assertFalse(rendered.contains("チーム詳細へ戻る") || rendered.contains("選手一覧へ戻る"));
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
        assertTrue(html.contains("取得に失敗") && html.contains("打撃成績ランキングへ戻る"));
        String back = link(html, URL + "?");
        assertTrue(back.contains("sort=homeRuns") && back.contains("size=25") && back.contains("page=1"));
        assertFalse(html.contains("試合一覧へ戻る"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"hitSeason=1999", "hitSeason=2025&hitSeason=2024", "hitPage=1",
            "hitSeason=2025&hitGameType=X", "hitSeason=2025&hitSort=bad", "hitSeason=2025&hitPage=0",
            "hitSeason=2025&listPage=2", "hitSeason=2025&hitReturnUrl=https://example.org",
            "hitSeason=2025&hitGameType=P&hitTeamId=119&hitLeague=AL", "hitSeason=2025&hitGameType=P&hitTeamId=999",
            "hitSeason=2025&teamId=119", "hitSeason=2025&from=players"})
    void rejectsInvalidReturn(String params) throws Exception {
        // 不正な条件や他の復帰経路の混入時は固定の内部パスだけを使用します。
        String html = page(DETAIL + "1?from=hitting&" + params);
        assertTrue(html.contains("href=\"" + URL + "\" class=\"app-button app-button-secondary\">← 打撃成績ランキングへ戻る"));
        assertFalse(html.contains("チーム詳細へ戻る") || html.contains("選手一覧へ戻る"));
    }
}
