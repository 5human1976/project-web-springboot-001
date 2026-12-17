package uechi.rankings.hitting;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static uechi.rankings.hitting.MlbHittingSeasonData.GameType.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import uechi.assets.MlbAssetModelAssembler;
import uechi.rankings.hitting.MlbHittingRankingCache.Result;
import uechi.rankings.hitting.MlbHittingRankingCache.State;
import uechi.rankings.hitting.MlbHittingSeasonData.Key;

/**
 * 【ソースファイル名】
 * MlbHittingRankingControllerTests.java
 *
 * 【概要】
 * 打撃ランキングの表示と更新要求を外部通信なしで検証します。
 *
 * 【作成日】2026-12-17
 * 【最終更新日】2026-12-17
 *
 * @author masa
 * @version 1.0
 */
@WebMvcTest(MlbHittingRankingController.class)
class MlbHittingRankingControllerTests {
    private static final String URL = "/mlb/rankings/hitting";
    private static final String POST = URL + "/refresh";
    private static final String FORM = "application/x-www-form-urlencoded";
    @Autowired MockMvc mvc;
    @MockitoBean MlbHittingRankingService service;
    @MockitoBean MlbHittingRankingCache cache;
    @MockitoBean MlbAssetModelAssembler assets;

    @BeforeEach
    void year() {
        // 年度境界に依存しないよう現在年度を固定します。
        when(cache.currentYear()).thenReturn(2026);
    }

    private Result result(State state, int count) {
        // 先頭4人を逆順に配置し、移籍と打数ゼロを含む成績を準備します。
        var players = new ArrayList<MlbHittingRankingItem>();
        for (int i = count; i >= 1; i--) {
            var stats = new MlbHittingStats(7, 15, i == 1 ? 0 : 10, null, 4, 1, 0,
                    i == 1 ? 4 : i <= 3 ? 3 : i == 4 ? 2 : 0, null, 0, 1, 1, null, 2, 1, 3, 1,
                    null, null, new BigDecimal("1.000"), 11, 0, 1, 1);
            players.add(new MlbHittingRankingItem(i, "LongPlayerNameForTesting" + i, i == 1 ? "山田 太郎" : null,
                    27, "DH", "L", "Japan", List.of(new MlbHittingTeamMembership(119,"Dodgers","LAD",104,203,true),
                    new MlbHittingTeamMembership(111,"Red Sox","BOS",103,201,true)), true, stats));
        }
        var data = new MlbHittingSeasonData(new Key(2026, R), Instant.parse("2026-01-01T17:00:00Z"), 2026,
                players, count == 0 ? Map.of() : Map.of(119L, players.getFirst().teams().getFirst(),
                        111L, players.getFirst().teams().getLast()), state == State.PARTIAL ? List.of("一部欠損") : List.of());
        return new Result(state, state == State.UNAVAILABLE ? null : data, null, null);
    }

    @Test
    void rendersTopFiftyAndAllMetrics() throws Exception {
        // 初期表示の順位、28列、文字表記と数値の区別をHTMLで確認します。
        when(service.load(2026, R, false, false)).thenReturn(result(State.FRESH, 51));
        String html = mvc.perform(get("/hub" + URL).contextPath("/hub")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertTrue(html.contains("href=\"/hub" + URL + "\""));
        assertTrue(html.contains("2026/01/02 02:00:00"));
        assertEquals(28, html.split("scope=\"col\"").length - 1);
        assertTrue(html.contains("HR ↓") && html.contains("山田 太郎"));
        assertTrue(html.contains("Dodgers") && html.contains("Red Sox"));
        var rows = html.split("<tbody>")[1].split("</tbody>")[0].replaceAll(">\\s+<", "><").split("<tr>");
        assertEquals(51, rows.length);
        for (int i : List.of(1,2,3,4)) {
            assertTrue(rows[i].strip().startsWith("<td>" + (i == 3 ? 2 : i) + "</td>"));
            assertTrue(rows[i].contains("Testing" + i + "<"));
        }
        assertFalse(rows[2].contains("山田"));
        assertTrue(rows[1].contains("<td>0</td><td>-</td>"));
        assertTrue(rows[1].contains("<td>50.0%</td>"));
        assertTrue(rows[1].contains("<td>-</td><td>1.000</td>"));
        assertTrue(rows[2].contains("<td>.400</td>"));
    }

    @Test
    void suppressesCommunicationDuringRateLimit() throws Exception {
        // 429受信後は別年度の取得でも通信せず、内部例外を含まない案内を表示します。
        var stub = new MlbHittingRankingApiServiceTests();
        var real = new MlbHittingRankingService(stub.api(new uechi.MlbApiThrottle(), "429"),
                new MlbHittingRankingCache());
        for (int year : List.of(2024, 2025)) {
            when(service.load(year, R, false, false)).thenAnswer(i -> real.load(year, R, false, false));
            String html = mvc.perform(get(URL).param("season", Integer.toString(year))).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            assertTrue(html.contains("取得失敗"));
            assertFalse(html.contains("Exception"));
        }
        assertEquals(1, stub.calls.size());
    }

    @ParameterizedTest
    @ValueSource(strings = {"season=1999","season=2027","season=x","gameType=X","gameType=R&gameType=P",
            "season=2025&season=2025","sort=unknown","unknown=1","minAge=40&maxAge=30","minAge=101",
            "minPA=0","qualification=custom","qualification=qualified&minPA=1","qualification=bad",
            "minGames=2147483648","minGames=-1","minGames=1.5","teamId=9223372036854775808",
            "page=0","page=9223372036854775808","page=-1","size=10","direction=down",
            "sort=hits&sort=hits","league=NL&division=201","division=206","position=bad","batSide=bad","country=bad"})
    void rejectsInvalid(String query) throws Exception {
        // 不正入力では年度別取得を開始しないことを確認します。
        mvc.perform(get(URL + "?" + query)).andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test
    void supportsHitsSortAndQualifiedFailure() throws Exception {
        // 前工程では未対応だった安打順を受け付け、判定失敗時に全選手を表示しないことを確認します。
        var data = result(State.FRESH, 52);
        when(service.load(2026, R, false, false)).thenReturn(data);
        when(service.load(2026, R, false, true)).thenReturn(new Result(State.FRESH, data.data(), null, "取得失敗"));
        String html = mvc.perform(get(URL + "?sort=hits&direction=asc&size=25&page=2"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertTrue(html.contains("H ↑") && html.contains("aria-sort=\"ascending\""));
        assertTrue(html.contains("52人中 26～50人") && html.contains("前へ") && html.contains("次へ"));
        assertTrue(html.contains("sort=hits&amp;direction=desc&amp;size=25&amp;season=2026&amp;gameType=R\""));
        String missing = mvc.perform(get(URL + "?qualification=qualified")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertTrue(missing.contains("規定打席情報を取得できません"));
        assertFalse(missing.contains("<tbody>") || missing.contains("検索結果は0件"));
    }

    @Test
    void rejectsUnknownOrConflictingTeamBeforeRefreshing() throws Exception {
        // 年度マスターが既にある場合は矛盾した所属条件で取得を開始しません。
        when(cache.peek(new Key(2026, R))).thenReturn(result(State.FRESH, 1));
        mvc.perform(get(URL + "?teamId=111&league=NL&qualification=qualified")).andExpect(status().isBadRequest());
        mvc.perform(get(URL + "?teamId=9999")).andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test
    void cachedFilteringAndSortingOnlyFetchQualificationOnce() throws Exception {
        // 実サービスの通信を置き換え、条件変更と規定判定で必要になる要求だけを数えます。
        String teams = """
                {"teams":[{"id":119,"name":"Dodgers","league":{"id":104},"division":{"id":203}}]}
                """;
        String names = """
                {"people":[{"id":1,"fullName":"山田 太郎"}]}
                """;
        var stub = new MlbHittingRankingApiServiceTests();
        String first = MlbHittingRankingApiServiceTests.row(1, 1);
        String all = MlbHittingRankingApiServiceTests.page(2, first, MlbHittingRankingApiServiceTests.row(2, 1));
        var api = stub.api(new uechi.MlbApiThrottle(), teams, all, names, teams, MlbHittingRankingApiServiceTests.page(1, first));
        var realCache = new MlbHittingRankingCache(java.time.Clock.fixed(
                Instant.parse("2026-01-01T00:00:00Z"), java.time.ZoneOffset.UTC));
        var real = new MlbHittingRankingService(api, realCache);
        when(service.load(eq(2025), eq(R), eq(false), anyBoolean()))
                .thenAnswer(i -> real.load(2025, R, false, i.getArgument(3)));
        mvc.perform(get(URL + "?season=2025")).andExpect(status().isOk());
        String html = mvc.perform(get(URL + "?season=2025&sort=avg&size=100").param("name", "山田太"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertTrue(html.contains("検索結果 1人中") && html.contains("%E5%B1%B1%E7%94%B0%E5%A4%AA"));
        assertEquals(4, stub.calls.size());
        for (String sort : List.of("hits", "avg")) {
            String filtered = mvc.perform(get(URL + "?season=2025&qualification=qualified&sort=" + sort))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            assertTrue(filtered.contains("検索結果 1人中"));
        }
        assertEquals(5, stub.calls.size());
    }

    @Test
    void refreshPreservesAllParametersAndCorrectsPage() throws Exception {
        // 全18条件をPOSTし、更新後の最終ページと特殊文字の復元を検証します。
        var session = new MockHttpSession();
        var data = result(State.FRESH, 26);
        when(cache.peek(new Key(2026, R))).thenReturn(data);
        when(service.load(2026, R, false, false)).thenReturn(result(State.FRESH, 60));
        when(service.load(2026, R, true, false)).thenReturn(data);
        var initial = mvc.perform(get(URL).session(session)).andReturn();
        String token = (String) initial.getModelAndView().getModel().get("refreshToken");
        var request = post(POST).session(session).contentType(FORM).param("refreshToken", token);
        for (var pair : ("season=2026&gameType=R&name=test&league=AL&division=201&teamId=111&position=DH"
                + "&minAge=27&maxAge=27&batSide=L&country=code:Japan&qualification=custom&minPA=15"
                + "&minGames=7&sort=ops&direction=asc&size=25&page=3").split("&")) {
            var parts = pair.split("=");
            request.param(parts[0], parts[1]);
        }
        var redirect = mvc.perform(request).andExpect(status().isSeeOther()).andReturn().getResponse().getRedirectedUrl();
        assertTrue(redirect.endsWith("page=2"));
        assertEquals(18, redirect.split("&").length);
        var html = mvc.perform(get(java.net.URI.create(redirect)).session(session)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertTrue(html.contains("26人中 26～26人") && html.contains("更新しました"));
        assertTrue(html.contains("OPS ↑") && html.contains("name=\"page\" value=\"2\""));
        verify(service).load(2026, R, false, false);
        verify(service).load(2026, R, true, false);
        var special = mvc.perform(post(POST).session(session).contentType(FORM).param("refreshToken", token)
                .param("season", "2026").param("gameType", "R").param("name", "太郎 +&%#<"))
                .andExpect(status().isSeeOther()).andReturn().getResponse().getRedirectedUrl();
        assertTrue(special.contains("%E5%A4%AA%E9%83%8E%20%2B%26%25%23%3C"));
        String empty = mvc.perform(get(java.net.URI.create(special)).session(session)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertTrue(empty.contains("検索結果は0件") && empty.contains("太郎 +&amp;%#&lt;"));
        verify(service).load(2026, R, false, false);
    }

    @ParameterizedTest
    @EnumSource(State.class)
    void displaysState(State state) throws Exception {
        // 過去年度のPを要求し、取得失敗と正常ゼロを区別します。
        when(service.load(2025, P, false, false)).thenReturn(result(state, 0));
        String html = mvc.perform(get(URL + "?season=2025&gameType=P")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertTrue(html.contains(switch (state) {
            case FRESH -> "取得済み";
            case PARTIAL -> "一部欠損";
            case UNAVAILABLE -> "取得失敗";
            case STALE -> "旧データ";
        }));
        assertEquals(state != State.UNAVAILABLE, html.contains("打撃成績はありません"));
    }

    @ParameterizedTest
    @EnumSource(value = State.class, names = {"FRESH","STALE","UNAVAILABLE"})
    void refreshDoesNotFetchAgain(State state) throws Exception {
        // 制限中を含め、更新後のGETはキャッシュ参照だけで完了します。
        var session = new MockHttpSession();
        when(service.load(2025, P, false, false)).thenReturn(result(State.FRESH, 0));
        var initial = mvc.perform(get(URL + "?season=2025&gameType=P").session(session)).andReturn();
        String token = (String) initial.getModelAndView().getModel().get("refreshToken");
        mvc.perform(post(POST).session(session).contentType(FORM).param("refreshToken", "bad")).andExpect(status().isForbidden());
        mvc.perform(post(POST).session(session).contentType(FORM).param("refreshToken", token).param("season","2025"))
                .andExpect(status().isBadRequest());
        var updated = result(state, 0);
        when(service.load(2025, P, true, false)).thenReturn(updated);
        when(cache.peek(new Key(2025, P))).thenReturn(updated);
        var redirect = mvc.perform(post(POST).session(session).contentType(FORM).param("refreshToken", token)
                .param("season","2025").param("gameType","P")).andExpect(status().isSeeOther())
                .andExpect(redirectedUrl(URL + "?season=2025&gameType=P")).andReturn();
        var html = mvc.perform(get(redirect.getResponse().getRedirectedUrl()).session(session))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertTrue(html.contains(state == State.FRESH ? "更新しました" : "更新に失敗"));
        verify(service).load(2025, P, false, false);
        verify(service).load(2025, P, true, false);
        verify(cache).peek(new Key(2025, P));
    }
}
