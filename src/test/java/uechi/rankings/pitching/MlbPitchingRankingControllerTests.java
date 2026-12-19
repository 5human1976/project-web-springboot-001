package uechi.rankings.pitching;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static uechi.rankings.pitching.MlbPitchingSeasonData.GameType.*;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.ui.ExtendedModelMap;

import tools.jackson.databind.json.JsonMapper;
import uechi.MlbApiThrottle;
import uechi.assets.MlbAssetModelAssembler;
import uechi.rankings.pitching.MlbPitchingRankingCache.Result;
import uechi.rankings.pitching.MlbPitchingRankingCache.State;
import uechi.rankings.pitching.MlbPitchingSeasonData.Key;

/**
 * 【ソースファイル名】
 * MlbPitchingRankingControllerTests.java
 *
 * 【概要】
 * 投手ランキングの表示と更新要求を外部通信なしで検証します。
 *
 * 【作成日】2026-12-19
 * 【最終更新日】2026-12-19
 *
 * @author masa
 * @version 1.0
 */
@WebMvcTest(MlbPitchingRankingController.class)
class MlbPitchingRankingControllerTests {
    private static final String URL = "/mlb/rankings/pitching";
    private static final String POST = URL + "/refresh";
    private static final String FORM = "application/x-www-form-urlencoded";
    @Autowired MockMvc mvc;
    @MockitoBean MlbPitchingRankingService service;
    @MockitoBean MlbPitchingRankingCache cache;
    @MockitoBean MlbAssetModelAssembler assets;

    @BeforeEach
    void year() {
        // 年度境界に依存しないよう現在年度を固定します。
        when(cache.currentYear()).thenReturn(2026);
    }

    private Result result(State state, int count) {
        // 規定未到達者の防御率を最良にして、規定到達者だけが順位計算に残ることを検査します。
        var mapper = new JsonMapper();
        var players = new ArrayList<MlbPitchingRankingItem>();
        var qualified = new HashSet<Long>();
        var teams = List.of(new MlbPitchingTeamMembership(119, "Dodgers", "LAD", 104, 203, true),
                new MlbPitchingTeamMembership(111, "Red Sox", "BOS", 103, 201, true));
        for (long id = count; id >= 0; id--) {
            // 選手IDの逆順に入力し、同じ表示値で異なる内部値と算出不能の行も含めます。
            int outs = id == 1 ? 390 : id <= 3 ? 187 : id == 5 ? 0 : 16;
            int earned = id == 0 ? 0 : id == 1 ? 25 : id <= 3 ? 12 : 2;
            var node = (tools.jackson.databind.node.ObjectNode) mapper.readTree(MlbPitchingRankingApiServiceTests.STAT);
            node.put("outs", outs);
            node.put("inningsPitched", (outs / 3) + "." + (outs % 3));
            node.put("earnedRuns", earned);
            String name = id == 0 ? "NotQualified" : "LongPlayerNameForTesting" + id;
            players.add(new MlbPitchingRankingItem(id + 100, name, id == 1 ? "山田 太郎" : null,
                    27, "P", "L", "R", "Japan", teams, true, MlbPitchingStats.parse(node)));
            if (id > 0) {
                qualified.add(id + 100);
            }
        }
        var data = new MlbPitchingSeasonData(new Key(2026, R), Instant.parse("2026-01-01T17:00:00Z"), 2026,
                players, Map.of(119L, teams.getFirst(), 111L, teams.getLast()),
                state == State.PARTIAL ? List.of("一部欠損 <script>alert(1)</script>") : List.of());
        return state == State.UNAVAILABLE ? new Result(state, null, null, "IllegalStateException C:\\private")
                : new Result(state, data, qualified, null);
    }

    @Test
    void displaysOnlyFiftyQualifiedPitchersAndAllColumns() throws Exception {
        // WAR配下のメニュー・両フォーム・成績表を実際のテンプレートで検証します。
        when(service.load(2026, R, false, true)).thenReturn(result(State.FRESH, 52));
        var html = mvc.perform(get("/hub" + URL).contextPath("/hub")).andExpect(status().isOk())
                .andExpect(model().attribute("season", 2026)).andExpect(model().attribute("gameType", "R"))
                .andReturn().getResponse().getContentAsString();
        assertTrue(html.contains("class=\"app-nav-link is-active\" href=\"/hub" + URL + "\""));
        assertTrue(html.contains("action=\"/hub" + POST + "\""));
        assertTrue(html.contains("2026/01/02 02:00:00（日本時間）"));
        assertTrue(html.contains("52人中 1～50人") && html.contains("規定投球回到達者"));
        assertTrue(html.contains("ERA ↑") && html.contains("aria-sort=\"ascending\""));
        assertEquals(32, html.split("<th scope=\"col\"").length - 1);
        for (var metric : MlbPitchingMetric.values()) {
            assertTrue(html.contains(metric.label + "　" + metric.description));
        }
        String body = html.split("<tbody>")[1].split("</tbody>")[0];
        assertEquals(50, body.split("<tr>").length - 1);
        assertTrue(body.contains("山田 太郎") && body.contains("Dodgers") && body.contains("Red Sox"));
        assertFalse(body.contains("NotQualified") || body.contains("/mlb/team/") || body.contains("<img "));
        assertFalse(body.contains("LongPlayerNameForTesting5<"));
        // 未登録でも選手名の詳細リンクと球団の文字が残り、同一球団は一度だけ参照します。
        assertEquals(50, body.split("href=\"/hub/mlb/player/").length - 1);
        verify(assets).teamLogo(119);
        verify(assets).teamLogo(111);
    }

    @Test
    void ranksByExactEraAndLeavesUnavailableLast() throws Exception {
        // 防御率表示は同じ1.73でも整数比で区別し、同順位内はID順とします。
        when(service.load(2026, R, false, true)).thenReturn(result(State.FRESH, 6));
        var html = mvc.perform(get(URL)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var rows = html.split("<tbody>")[1].split("</tbody>")[0].split("<tr>");
        String[] rank = {"1", "2", "2", "4", "4", "-"};
        int[] ids = {1, 2, 3, 4, 6, 5};
        for (int i = 0; i < ids.length; i++) {
            String row = rows[i + 1];
            assertTrue(row.stripLeading().startsWith("<td>" + rank[i] + "</td>"));
            assertTrue(row.contains("LongPlayerNameForTesting" + ids[i] + "<"));
            assertTrue(row.contains("class=\"is-ranked\">" + (i < 3 ? "1.73" : i == 5 ? "-" : "3.38") + "</td>"));
        }
        assertTrue(rows[6].contains("<td>0.0</td>") && rows[6].contains("<td>0</td>"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"season=1999", "season=2027", "season=", "season=2025&season=2026",
            "gameType=X", "gameType=R&gameType=P", "page=0", "refreshToken=bad",
            "unknown=1", "page=9223372036854775808", "size=30", "position=SP", "role=closer",
            "league=AL&division=203", "league=MLB", "division=206", "teamId=-1", "minAge=20&maxAge=19",
            "minAge=-1", "maxAge=101", "country=raw:Japan", "batSide=B", "throwSide=B", "name=a&name=b",
            "qualification=custom", "qualification=all&minIP=10.1", "qualification=other", "minGames=2147483648",
            "sort=outs", "direction=up", "name=" + "12345678901234567890123456789012345678901234567890"
                    + "123456789012345678901234567890123456789012345678901"})
    void invalidInputDoesNotLoad(String query) throws Exception {
        // 受け付けていない条件は外部通信前に拒否します。
        mvc.perform(get(URL + "?" + query)).andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @ParameterizedTest
    @EnumSource(State.class)
    void displaysState(State state) throws Exception {
        // 取得状態に応じて案内を出し、内部情報や未エスケープの文字列を出力しないことを確認します。
        when(service.load(2026, R, false, true)).thenReturn(result(state, 0));
        var html = mvc.perform(get(URL)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertTrue(html.contains(switch (state) {
            case FRESH -> "取得済み";
            case PARTIAL -> "一部欠損 &lt;script&gt;";
            case STALE -> "旧データ";
            case UNAVAILABLE -> "取得失敗";
        }));
        assertFalse(html.contains("IllegalStateException") || html.contains("C:\\private") || html.contains("<script>alert"));
        assertEquals(state != State.UNAVAILABLE, html.contains("規定投球回到達者はいません"));
        assertFalse(html.contains("NotQualified"));
    }

    @Test
    void qualificationFailureNeverFallsBackToAll() throws Exception {
        // 規定判定の取得失敗を空集合と区別し、全投手の順位表を出さないことを確認します。
        var all = result(State.FRESH, 2);
        when(service.load(2000, P, false, true)).thenReturn(new Result(State.FRESH, all.data(), null, "internal details"));
        var html = mvc.perform(get(URL + "?season=2000&gameType=P")).andExpect(status().isOk())
                .andExpect(model().attribute("season", 2000)).andExpect(model().attribute("gameType", "P"))
                .andReturn().getResponse().getContentAsString();
        assertTrue(html.contains("規定投球回情報を取得できません"));
        assertFalse(html.contains("<tbody>") || html.contains("規定投球回到達者はいません") || html.contains("internal details"));
        verify(service).load(2000, P, false, true);
        verifyNoMoreInteractions(service);
    }

    @Test
    void refreshesPostseasonWithoutRetryingFailedQualification() throws Exception {
        // 別年度のポストシーズンをWAR配下で更新し、規定判定の失敗時も同一の条件へ戻します。
        var session = new MockHttpSession();
        var key = new Key(2025, P);
        var sample = result(State.FRESH, 2);
        var data = new MlbPitchingSeasonData(key, sample.data().fetchedAt(), 2026,
                sample.data().items(), sample.data().teams(), List.of());
        var initial = new Result(State.FRESH, data, sample.qualifiedIds(), null);
        var failed = new Result(State.FRESH, data, null, "internal");
        when(service.load(2025, P, false, true)).thenReturn(initial);
        when(service.load(2025, P, true, true)).thenReturn(failed);
        when(cache.peek(key)).thenReturn(failed);
        String url = "/hub" + URL + "?season=2025&gameType=P";
        var page = mvc.perform(get(url).contextPath("/hub").session(session))
                .andExpect(status().isOk()).andReturn();
        assertTrue(page.getResponse().getContentAsString().contains("2025年 ポストシーズン"));
        String token = (String) page.getModelAndView().getModel().get("refreshToken");
        mvc.perform(post("/hub" + POST).contextPath("/hub").session(session).contentType(FORM)
                .param("refreshToken", token).param("season", "2025").param("gameType", "P"))
                .andExpect(status().isSeeOther()).andExpect(redirectedUrl(url));
        String html = mvc.perform(get(url).contextPath("/hub").session(session))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertTrue(html.contains("規定投球回情報を取得できません"));
        assertFalse(html.contains("<tbody>") || html.contains("internal"));
        verify(service).load(2025, P, false, true);
        verify(service).load(2025, P, true, true);
        verify(cache).peek(key);
        verifyNoMoreInteractions(service);
    }

    @Test
    void preservesAllTwentyFieldsAndClampsPageAfterRefresh() throws Exception {
        // 3ページ目にある移籍投手の検索を再現し、更新で2ページに減る場合の復帰先を検証します。
        var session = new MockHttpSession();
        var key = new Key(2026, R);
        var initial = result(State.FRESH, 55);
        var updated = result(State.FRESH, 35);
        when(cache.peek(key)).thenReturn(initial, initial, updated);
        when(service.load(2026, R, false, false)).thenReturn(initial);
        when(service.load(2026, R, true, false)).thenReturn(updated);
        String query = "season=2026&gameType=R&name=LongPlayer&league=NL&division=203&teamId=119&position=P"
                + "&role=both&minAge=27&maxAge=27&batSide=L&throwSide=R&country=code:Japan"
                + "&qualification=custom&minIP=5.1&minGames=7&sort=strikeOuts&direction=desc&size=25&page=3";
        var first = mvc.perform(get("/hub" + URL + "?" + query).contextPath("/hub").session(session))
                .andExpect(status().isOk()).andReturn();
        String html = first.getResponse().getContentAsString();
        assertTrue(html.contains("54人中 51～54人") && html.contains("K ↓") && html.contains("3 / 3 ページ"));
        assertTrue(html.contains("aria-sort=\"descending\"") && html.contains("前へ"));
        var params = (Map<?, ?>) first.getModelAndView().getModel().get("params");
        assertEquals(20, params.size());
        var update = post("/hub" + POST).contextPath("/hub").session(session).contentType(FORM)
                .param("refreshToken", (String) first.getModelAndView().getModel().get("refreshToken"));
        params.forEach((keyName, value) -> {
            // 更新フォームの隠し項目に検索値が残っていることを確認します。
            assertTrue(html.contains("name=\"" + keyName + "\" value=\"" + value + "\""), keyName.toString());
            update.param(keyName.toString(), value.toString());
        });
        var redirect = mvc.perform(update).andExpect(status().isSeeOther()).andReturn().getResponse().getRedirectedUrl();
        assertTrue(redirect.startsWith("/hub" + URL + "?"));
        assertFalse(redirect.contains("refreshToken"));
        var next = mvc.perform(get(java.net.URI.create(redirect)).contextPath("/hub").session(session))
                .andExpect(status().isOk()).andReturn();
        var expected = new java.util.LinkedHashMap<Object, Object>(params);
        expected.put("page", "2");
        assertEquals(expected, next.getModelAndView().getModel().get("params"));
        assertTrue(next.getResponse().getContentAsString().contains("34人中 26～34人"));
        verify(service).load(2026, R, false, false);
        verify(service).load(2026, R, true, false);
        verifyNoMoreInteractions(service);
    }

    @Test
    void encodesNamesAndDoesNotFetchQualificationForAll() throws Exception {
        // 日本語と予約文字を含む選手名を更新後のURLから復元します。
        var session = new MockHttpSession();
        var data = result(State.FRESH, 4).data();
        var all = new Result(State.FRESH, data, null, null);
        when(service.load(2026, R, false, false)).thenReturn(all);
        when(service.load(2026, R, true, false)).thenReturn(all);
        when(cache.peek(data.key())).thenReturn(all);
        var initial = mvc.perform(get(URL).session(session).param("qualification", "all"))
                .andExpect(status().isOk()).andReturn();
        assertTrue(initial.getResponse().getContentAsString().contains("NotQualified"));
        String name = "山田 +&%#?=太郎";
        String token = (String) initial.getModelAndView().getModel().get("refreshToken");
        String url = mvc.perform(post(POST).contentType(FORM).session(session).param("refreshToken", token)
                .param("season", "2026").param("gameType", "R").param("qualification", "all").param("name", name))
                .andExpect(status().isSeeOther()).andReturn().getResponse().getRedirectedUrl();
        assertTrue(url.contains("%20%2B%26%25%23%3F%3D"));
        var page = mvc.perform(get(java.net.URI.create(url)).session(session)).andExpect(status().isOk()).andReturn();
        var params = (Map<?, ?>) page.getModelAndView().getModel().get("params");
        assertEquals(name, params.get("name"));
        String html = page.getResponse().getContentAsString();
        assertTrue(html.contains("検索結果は0件") && html.contains("データを更新しました"));
        verify(service).load(2026, R, false, false);
        verify(service).load(2026, R, true, false);
        verifyNoMoreInteractions(service);
    }

    @Test
    void reusesSeasonAndFetchesQualifiedOnlyOnceAcrossSearches() {
        // HTTP応答だけを差し替え、同じ年度・区分の検索操作を実際のサービスとキャッシュに通します。
        var stub = new MlbPitchingRankingApiServiceTests();
        String teams = """
                {"teams":[{"id":119,"name":"Dodgers","league":{"id":104},"division":{"id":203}}]}
                """;
        String players = MlbPitchingRankingApiServiceTests.page(1, MlbPitchingRankingApiServiceTests.row(1, 1));
        var api = stub.api(new MlbApiThrottle(), teams, players, "{\"people\":[]}", players);
        var clock = Clock.fixed(Instant.parse("2025-06-01T00:00:00Z"), ZoneOffset.UTC);
        var realCache = new MlbPitchingRankingCache(clock);
        var controller = new MlbPitchingRankingController(new MlbPitchingRankingService(api, realCache), realCache, assets);
        for (String mode : List.of("all", "custom", "qualified", "qualified", "all")) {
            // 検索・並べ替え・ページ補正ごとに同じ選手が残り、規定判定以外の追加通信がないことを確認します。
            var request = new MockHttpServletRequest();
            request.setParameter("qualification", mode);
            if ("custom".equals(mode)) {
                request.setParameter("minIP", "5.1");
                request.setParameter("role", "both");
            }
            request.setParameter("position", "TWP");
            request.setParameter("throwSide", "S");
            request.setParameter("sort", "qualified".equals(mode) ? "wins" : "era");
            request.setParameter("page", "2");
            var model = new ExtendedModelMap();
            controller.show(request, new MockHttpServletResponse(), model);
            var result = (MlbPitchingRankingResult) model.get("result");
            assertEquals(1, result.matched());
            assertEquals(1, result.page());
            if ("custom".equals(mode)) {
                assertEquals(3, stub.calls.size());
            }
        }
        assertEquals(4, stub.calls.size());
        assertTrue(stub.calls.getLast().uri().getQuery().contains("playerPool=Qualified"));
    }

    @Test
    void rejectsConflictingTeamBeforeLoadingQualified() throws Exception {
        // 年度マスターがある場合はリーグ違いと未登録球団を通信前に拒否します。
        when(cache.peek(new Key(2026, R))).thenReturn(result(State.FRESH, 4));
        mvc.perform(get(URL + "?teamId=119&league=AL")).andExpect(status().isBadRequest());
        mvc.perform(get(URL + "?teamId=999")).andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test
    void validatesRefreshBeforeRequestingData() throws Exception {
        // 正規画面で発行したトークンを使い、送信元と対象区分の検証を確認します。
        var session = new MockHttpSession();
        when(service.load(2026, R, false, true)).thenReturn(result(State.FRESH, 0));
        var page = mvc.perform(get(URL).session(session)).andReturn();
        String token = (String) page.getModelAndView().getModel().get("refreshToken");
        mvc.perform(post(POST).session(session).contentType(FORM).param("refreshToken", "bad"))
                .andExpect(status().isForbidden());
        mvc.perform(post(POST).session(session).contentType(FORM).param("refreshToken", token, token))
                .andExpect(status().isForbidden());
        mvc.perform(post(POST).session(session).contentType(FORM).param("refreshToken", token)
                .header("Origin", "https://example.org").param("season","2026").param("gameType","R"))
                .andExpect(status().isForbidden());
        mvc.perform(post(POST).session(session).contentType(FORM).param("refreshToken", token)
                .param("season", "2026")).andExpect(status().isBadRequest());
        verify(service).load(2026, R, false, true);
        verifyNoMoreInteractions(service);
    }

    @ParameterizedTest
    @EnumSource(value = State.class, names = {"FRESH","STALE","UNAVAILABLE"})
    void refreshDoesNotFetchAgain(State state) throws Exception {
        // 制限中を含め、更新後のGETはキャッシュ参照だけで完了します。
        var session = new MockHttpSession();
        when(service.load(2026, R, false, true)).thenReturn(result(State.FRESH, 0));
        var initial = mvc.perform(get(URL + "?season=2026&gameType=R").session(session)).andReturn();
        String token = (String) initial.getModelAndView().getModel().get("refreshToken");
        var updated = result(state, 0);
        when(service.load(2026, R, true, true)).thenReturn(updated);
        when(cache.peek(new Key(2026, R))).thenReturn(updated);
        var redirect = mvc.perform(post(POST).header("Origin","http://localhost").session(session).contentType(FORM).param("refreshToken", token)
                .param("season","2026").param("gameType","R")).andExpect(status().isSeeOther())
                .andExpect(redirectedUrl(URL + "?season=2026&gameType=R")).andReturn();
        var html = mvc.perform(get(redirect.getResponse().getRedirectedUrl()).session(session))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertTrue(html.contains(state == State.FRESH ? "更新しました" : "更新に失敗"));
        verify(service).load(2026, R, false, true);
        verify(service).load(2026, R, true, true);
        verify(cache).peek(new Key(2026, R));
    }
}
