package uechi.players;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Instant;
import java.time.Year;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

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
import uechi.players.MlbPlayerListCache.LoadResult;
import uechi.players.MlbPlayerListCache.State;

/**
 * 【ソースファイル名】
 * MlbPlayerListControllerTests.java
 *
 * 【概要】
 * 固定した年度別データで一覧画面の表示と更新後の通信抑止を確認します。
 *
 * 【作成日】2026-12-16
 * 【最終更新日】2026-12-16
 *
 * @author masa
 * @version 1.0
 */
@WebMvcTest({MlbPlayerListController.class, MlbController.class})
class MlbPlayerListControllerTests {
    private static final String URL = "/mlb/players";
    private static final String FORM = "application/x-www-form-urlencoded";
    private static final int CURRENT = Year.now(ZoneId.of("Asia/Tokyo")).getValue();

    @Autowired
    private MockMvc mvc;
    @MockitoBean
    private MlbPlayerListService service;
    @MockitoBean
    private MlbPlayerListCache cache;
    @MockitoBean
    private MlbAssetModelAssembler assets;
    @MockitoBean
    private MlbPlayerService profiles;
    @MockitoBean
    private MlbGameService games;
    @MockitoBean
    private MlbTeamService teams;
    @MockitoBean
    private MlbStandingsService standings;
    @MockitoBean
    private MlbPostseasonService postseason;

    private MlbPlayerListItem player(long id, String name, String japanese) {
        // 2球団の背番号と出場位置を別々に用意し、先頭ゼロと参考番号を混在させます。
        var first = new MlbPlayerTeamMembership(121, "New York Mets", "NYM", 104, 204,
                List.of("0", "00", "21"), new LinkedHashSet<>(List.of("P", "DH")), null, null, true, Set.of("00"));
        var last = new MlbPlayerTeamMembership(140, "Texas Rangers", "TEX", 103, 200,
                List.of("31"), Set.of("SS"), null, null, true, Set.of());
        return new MlbPlayerListItem(id, name, japanese, null, 31, "TWP", Set.of("P", "DH", "SS"),
                "L", "S", 193, 95, "VEN", List.of(first, last));
    }

    private LoadResult result(State state, List<MlbPlayerListItem> players) {
        // UTCの日付が日本時間で翌日になる固定日時と、安全でない警告候補を設定します。
        var options = new MlbPlayerSeasonData.Options(List.of(), List.of(), List.of(), Map.of("Venezuela", "ベネズエラ"));
        var data = new MlbPlayerSeasonData(2025, Instant.parse("2025-12-31T15:02:03Z"), players,
                List.of(), state != State.PARTIAL, CURRENT, options);
        return new LoadResult(state, state == State.UNAVAILABLE ? null : data,
                List.of("IllegalStateException C:\\internal\\secret"));
    }

    private MvcResult show(MockHttpSession session) throws Exception {
        // 実際のフォーム描画と同じセッションで更新用の値を取得します。
        return mvc.perform(get(URL).param("season", "2025").session(session))
                .andExpect(status().isOk()).andReturn();
    }

    private String token(MockHttpSession session) throws Exception {
        // 発行されたトークンがPOSTフォームに含まれることを確認します。
        when(service.getSeason(2025)).thenReturn(result(State.FRESH, List.of()));
        var page = show(session);
        String value = (String) page.getModelAndView().getModel().get("refreshToken");
        assertTrue(value.length() >= 40);
        assertTrue(page.getResponse().getContentAsString().contains("value=\"" + value + "\""));
        clearInvocations(service);
        return value;
    }

    @Test
    void rendersPlayersInContextWithClubNumbersAndJapaneseTime() throws Exception {
        // 既存メニューと出典を維持し、WARのコンテキストパスを各URLに反映します。
        String url = "/assets/images/teams/121/logos/alternate/primary.png";
        when(assets.teamLogo(121)).thenReturn(new AssetReference(url, "", true));
        when(assets.teamLogo(140)).thenReturn(new AssetReference(null, "", false));
        when(service.getSeason(2025)).thenReturn(result(State.FRESH, List.of(
                player(10, "Shohei Ohtani", "大谷 翔平"), player(11, "Christian Encarnacion-Strand", null))));
        String html = mvc.perform(get("/portal" + URL).contextPath("/portal").param("season", "2025"))
                .andExpect(status().isOk()).andExpect(model().attribute("total", 2))
                .andReturn().getResponse().getContentAsString();
        for (String expected : List.of("MLB 選手一覧", "/portal/css/pages/player-list.css", "/portal/mlb/players/refresh",
                "href=\"/portal/mlb/players\"", "aria-current=\"page\"", "SportsLogos.Net", "取得済み",
                "2026/01/01 00:02:03", "Shohei Ohtani", "大谷 翔平", ">31<", ">193<", ">95<",
                ">左<", ">両<", "ベネズエラ", ">TWP<", ">0</span>", ">00</span><small>（参考）</small>")) {
            assertTrue(html.contains(expected), expected);
        }
        assertEquals(1, html.split("aria-current=\"page\"").length - 1);
        assertTrue(html.contains("app-nav-link is-active\" href=\"/portal/mlb/players\""));
        assertFalse(html.contains("IllegalStateException"));
        assertTrue(html.contains("/portal/mlb/player/10?from=players&amp;season=2025&amp;listSeason=2025"));
        assertEquals(2, html.split("class=\"team-logo team-logo-table\"").length - 1);
        assertEquals(2, html.split(Pattern.quote("src=\"/portal" + url + "\" alt=\"\"")).length - 1);
        assertFalse(html.contains("/images/teams/140/"));
        String body = html.substring(html.indexOf("<tbody>"), html.indexOf("</tbody>"));
        assertEquals(2, body.split("<a ").length - 1);
        assertEquals(2, body.split("class=\"app-link players-name\"").length - 1);
        assertFalse(html.contains("/mlb/team/"));
        assertTrue(html.indexOf("New York Mets") < html.indexOf(">21</span>"));
        assertTrue(html.indexOf(">21</span>") < html.indexOf("P / DH"));
        assertTrue(html.indexOf("P / DH") < html.indexOf("Texas Rangers"));
        assertTrue(html.indexOf("Texas Rangers") < html.indexOf(">31</span>"));
        assertTrue(html.indexOf(">31</span>") < html.indexOf(">SS</span>"));
        verify(assets).teamLogo(121);
        verify(assets).teamLogo(140);
    }

    @Test
    void defaultsToJapanYearAndAcceptsOldestYear() throws Exception {
        // 初期年度と下限の選択を検証します。
        when(service.getSeason(anyInt())).thenReturn(result(State.FRESH, List.of()));
        mvc.perform(get(URL)).andExpect(status().isOk()).andExpect(model().attribute("season", CURRENT));
        mvc.perform(get(URL).param("season", "2000")).andExpect(status().isOk())
                .andExpect(model().attribute("season", 2000));
        verify(service).getSeason(CURRENT);
        verify(service).getSeason(2000);
    }

    @ParameterizedTest
    @ValueSource(strings = {"1999", "0000", "2025x", "", "2147483648", " 2025", "2025,2024"})
    void rejectsMalformedSeasonsBeforeLoading(String value) throws Exception {
        // 不正値はフォームにエラーを表示し、APIとキャッシュを呼び出さないことを確認します。
        mvc.perform(get(URL).param("season", value)).andExpect(status().isBadRequest())
                .andExpect(model().attributeExists("errorMessage"));
        verifyNoInteractions(service, cache);
    }

    @Test
    void rejectsDuplicateAndFutureYears() throws Exception {
        // 重複する年度と未来の年度を拒否します。
        mvc.perform(get(URL).param("season", "2025", "2025")).andExpect(status().isBadRequest());
        mvc.perform(get(URL).param("unknown", "1")).andExpect(status().isBadRequest());
        mvc.perform(get(URL).param("season", String.valueOf(CURRENT + 1))).andExpect(status().isBadRequest());
        verifyNoInteractions(service, cache);
    }

    @Test
    void escapesNamesSuppressesDuplicatesAndPreservesMissingFields() throws Exception {
        // 取得した名前をエスケープし、日本語欠損と同じ英語名の再表示を抑止します。
        var unknown = new MlbPlayerListItem(20, "NoClub", null, null, null, null, Set.of(),
                null, "R", null, null, "Unknown", List.of());
        when(service.getSeason(2025)).thenReturn(result(State.FRESH,
                List.of(player(10, "<script>bad()</script>", null), player(11, "Unique", "Unique"), unknown)));
        String html = show(new MockHttpSession()).getResponse().getContentAsString();
        assertTrue(html.contains("&lt;script&gt;bad()&lt;/script&gt;"));
        assertFalse(html.contains("<script>bad()"));
        assertEquals(1, html.split("Unique").length - 1);
        assertFalse(html.contains("class=\"players-ja\""));
        assertTrue(html.contains(">Unknown<"));
        assertTrue(html.contains(">右<"));
        assertTrue(html.contains("app-table-number\">-<"));
    }

    @Test
    void paginatesWithoutChangingSeasonData() throws Exception {
        // 同名時のID昇順と、年度全体の件数と先頭50人の区別を確認します。
        var players = new ArrayList<MlbPlayerListItem>();
        players.add(player(500, "ZZZ Hidden", null));
        for (int id = 149; id >= 100; id--) {
            players.add(player(id, "Same", null));
        }
        var loaded = result(State.FRESH, players);
        when(service.getSeason(2025)).thenReturn(loaded);
        String html = show(new MockHttpSession()).getResponse().getContentAsString();
        assertTrue(html.contains("51人"));
        assertTrue(html.contains("1～50件表示"));
        assertTrue(html.contains("rel=\"next\""));
        assertFalse(html.contains("ZZZ Hidden"));
        assertEquals(50, html.split("scope=\"row\"").length - 1);
        assertTrue(html.indexOf(">100</td>") < html.indexOf(">149</td>"));
        assertEquals(500, loaded.data().players().getFirst().playerId());
    }

    @ParameterizedTest
    @EnumSource(State.class)
    void rendersRefreshOnceForEveryOutcome(State state) throws Exception {
        // 4状態すべてでPOSTの後はFlash属性とpeekだけを使い、再通信しないことを確認します。
        var session = new MockHttpSession();
        String csrf = token(session);
        var loaded = result(state, List.of(player(42, "Example", null)));
        when(service.refresh(2025)).thenReturn(loaded);
        when(cache.peek(2025)).thenReturn(loaded);
        var response = mvc.perform(post("/portal" + URL + "/refresh").contentType(FORM).contextPath("/portal").session(session)
                .param("season", "2025").param("refreshToken", csrf).header("Origin", "http://localhost"))
                .andExpect(status().isSeeOther()).andExpect(redirectedUrl("/portal/mlb/players?season=2025"))
                .andReturn();
        assertFalse(response.getResponse().getRedirectedUrl().contains(csrf));
        String html = mvc.perform(get("/portal/mlb/players?season=2025").contextPath("/portal").session(session))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertTrue(html.contains(switch (state) {
            case FRESH -> "選手情報を更新しました。";
            case STALE -> "前回成功日時";
            case PARTIAL -> "一部の補助情報を取得できませんでした";
            case UNAVAILABLE -> "選手情報を取得できませんでした";
        }));
        assertEquals(state != State.UNAVAILABLE, html.contains("Example"));
        assertEquals(state != State.UNAVAILABLE, html.contains("2026/01/01 00:02:03"));
        assertFalse(html.contains("secret"));
        assertFalse(html.contains("<strong>0人</strong>"));
        verify(service).refresh(2025);
        verify(cache).peek(2025);
        verifyNoMoreInteractions(service);
    }

    @Test
    void distinguishesEmptySeasonFromEviction() throws Exception {
        // 正常0件では件数を表示し、更新後の追放時は通信せず再表示方法を案内します。
        var session = new MockHttpSession();
        when(service.getSeason(2025)).thenReturn(result(State.FRESH, List.of()));
        var page = show(session);
        assertTrue(page.getResponse().getContentAsString().contains("出場実績のある選手はいません"));
        when(cache.peek(2025)).thenReturn(result(State.UNAVAILABLE, List.of()));
        mvc.perform(get(URL).param("season", "2025").session(session)
                        .flashAttr("updatedSeason", 2025).flashAttr("updatedState", State.FRESH))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("更新結果がキャッシュにありません")));
        verify(service, times(1)).getSeason(2025);
    }

    @Test
    @SuppressWarnings("unchecked")
    void throttlingSurvivesChangingYearAndSubmittingRefresh() throws Exception {
        // HTTPクライアントだけを置き換え、年度をまたぐ通信制限を実際の取得処理で確認します。
        var client = mock(HttpClient.class);
        HttpResponse<String> reply = mock(HttpResponse.class);
        when(reply.statusCode()).thenReturn(429);
        when(reply.headers()).thenReturn(HttpHeaders.of(Map.of("Retry-After", List.of("120")), (k, v) -> true));
        when(client.send(any(), any(HttpResponse.BodyHandler.class))).thenReturn(reply);
        var local = new MlbPlayerListCache();
        var real = new MlbPlayerListService(new MlbPlayerListApiService(client, new JsonMapper()), local);
        when(service.getSeason(anyInt())).thenAnswer(call -> real.getSeason(call.getArgument(0)));
        when(service.refresh(2025)).thenAnswer(call -> real.refresh(2025));
        when(cache.peek(2025)).thenAnswer(call -> local.peek(2025));

        // 初回の429以降は別年度、手動更新、リダイレクトのいずれも追加通信を抑止します。
        var session = new MockHttpSession();
        String csrf = (String) show(session).getModelAndView().getModel().get("refreshToken");
        mvc.perform(get(URL).param("season", "2024")).andExpect(model().attribute("state", "UNAVAILABLE"));
        mvc.perform(post(URL + "/refresh").contentType(FORM).session(session)
                        .param("season", "2025").param("refreshToken", csrf))
                .andExpect(status().isSeeOther());
        mvc.perform(get(URL + "?season=2025").session(session))
                .andExpect(model().attribute("refreshNotice", "選手情報を更新できませんでした。"));
        verify(cache).peek(2025);
        verify(client, times(1)).send(any(), any(HttpResponse.BodyHandler.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void timeoutDisplaysSafeFailureAndPartialWarningsAreFiltered() throws Exception {
        // 必須通信のタイムアウト内容を画面へ出力しないことを確認します。
        var client = mock(HttpClient.class);
        when(client.send(any(), any(HttpResponse.BodyHandler.class))).thenThrow(new HttpTimeoutException("secret"));
        var real = new MlbPlayerListService(new MlbPlayerListApiService(client, new JsonMapper()), new MlbPlayerListCache());
        when(service.getSeason(2025)).thenAnswer(call -> real.getSeason(2025));
        String html = show(new MockHttpSession()).getResponse().getContentAsString();
        assertTrue(html.contains("選手情報を取得できませんでした"));
        assertFalse(html.contains("secret"));

        // 部分取得時は許可された補助情報の警告だけを表示します。
        String warning = "日本語名の取得に失敗しました。";
        var partial = result(State.PARTIAL, List.of(player(42, "Example", null)));
        doReturn(new LoadResult(State.PARTIAL, partial.data(), List.of(warning, "secret"))).when(service).getSeason(2025);
        html = show(new MockHttpSession()).getResponse().getContentAsString();
        assertTrue(html.contains(warning));
        assertFalse(html.contains("secret"));
    }

    @Test
    void checksTokenOriginAndYearBeforeRefresh() throws Exception {
        // 認証情報の欠損・不一致、別セッション、不正な送信元、年度不正を拒否します。
        var session = new MockHttpSession();
        String csrf = token(session);
        String endpoint = URL + "/refresh";
        mvc.perform(post(endpoint).contentType(FORM).session(session).param("refreshToken", csrf)
                .param("season", "2025").param("next", "https://example.org")).andExpect(status().isBadRequest())
                .andExpect(model().attributeExists("errorMessage"));
        mvc.perform(post(endpoint).contentType(FORM).session(session).param("season", "2025")).andExpect(status().isForbidden());
        mvc.perform(post(endpoint).contentType(FORM).session(session).param("refreshToken", "wrong")).andExpect(status().isForbidden());
        mvc.perform(post(endpoint).contentType(FORM).session(new MockHttpSession()).param("refreshToken", csrf))
                .andExpect(status().isForbidden());
        mvc.perform(post(endpoint).contentType(FORM).session(session).param("refreshToken", csrf).param("season", "2025")
                .header("Origin", "https://example.org")).andExpect(status().isForbidden());
        mvc.perform(post(endpoint).contentType(FORM).session(session).param("refreshToken", csrf)).andExpect(status().isBadRequest());
        mvc.perform(post(endpoint).contentType(FORM).session(session).param("refreshToken", csrf).param("season", "2025", "2024"))
                .andExpect(status().isBadRequest());
        mvc.perform(get(endpoint)).andExpect(status().isMethodNotAllowed());
        verifyNoInteractions(service, cache);
    }

    @Test
    void searchesWholeYearAndKeepsLinksInContext() throws Exception {
        // 先頭50件より後ろの選手も含めて検索し、対象ページと条件付きリンクを確認します。
        var players = new ArrayList<MlbPlayerListItem>();
        for (int i = 1; i <= 101; i++) {
            players.add(player(i, "A&B " + i, "選手" + i));
        }
        when(service.getSeason(2025)).thenReturn(result(State.FRESH, players));
        String html = mvc.perform(get("/hub" + URL).contextPath("/hub").param("season", "2025")
                .param("name", "A&B").param("page", "2").param("sort", "id").param("size", "25"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertTrue(html.contains("26～50件表示"));
        assertTrue(html.contains("A&amp;B 26"));
        assertTrue(html.contains("href=\"/hub/mlb/players?season=2025\""));
        assertTrue(html.contains("name=A%26B"));
        assertTrue(html.contains("page=3"));
        assertTrue(html.contains("aria-sort=\"ascending\""));
        assertTrue(html.contains("name=\"page\" value=\"2\""));
        String form = html.substring(html.indexOf("<details"), html.indexOf("</details>"));
        assertFalse(form.contains("name=\"page\""));
        assertTrue(form.contains("value=\"A&amp;B\""));
        assertTrue(form.contains("value=\"25\" selected"));
        assertTrue(html.lines().filter(line -> line.contains("direction=desc")).noneMatch(line -> line.contains("page=")));

        // 検索結果0件と年度の出場者0人を区別し、危険な入力をエスケープします。
        html = mvc.perform(get(URL).param("season", "2025").param("name", "<script>"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertTrue(html.contains("条件に一致する選手はいません"));
        assertTrue(html.contains("&lt;script&gt;"));
        assertFalse(html.contains("class=\"players-pages\""));
        assertFalse(html.contains("件表示"));
        html = mvc.perform(get(URL).param("season", "2025").param("playerId", "101"))
                .andReturn().getResponse().getContentAsString();
        assertTrue(html.contains("選手101"));
        assertTrue(html.contains("1～1件表示"));
    }

    @Test
    void keepsEncodedConditionsAcrossRefresh() throws Exception {
        // 日本語とURL予約文字を含む確定条件で更新し、実際のLocationに従って再表示します。
        var session = new MockHttpSession();
        String csrf = token(session);
        var data = result(State.FRESH, List.of(player(51, "Test", "大谷 & +")));
        when(service.refresh(2025)).thenReturn(data);
        when(cache.peek(2025)).thenReturn(data);
        String location = mvc.perform(post("/hub" + URL + "/refresh").contextPath("/hub").contentType(FORM)
                .session(session).param("refreshToken", csrf).param("season", "2025").param("name", "大谷 & +")
                .param("page", "3").param("direction", "desc").param("sort", "weight").param("size", "25"))
                .andExpect(status().isSeeOther()).andReturn().getResponse().getRedirectedUrl();
        assertTrue(location.startsWith("/hub/mlb/players?"));
        assertTrue(location.contains("page=3"));
        assertFalse(location.contains(csrf));
        String html = mvc.perform(get(java.net.URI.create(location)).contextPath("/hub").session(session))
                .andExpect(status().isOk()).andExpect(model().attribute("sort", "weight"))
                .andExpect(model().attribute("direction", "desc")).andExpect(model().attribute("size", 25))
                .andReturn().getResponse().getContentAsString();
        assertTrue(html.contains("1～1件表示"));
        assertTrue(html.contains("選手情報を更新しました"));
        verify(cache).peek(2025);
        verify(service).refresh(2025);
        verifyNoMoreInteractions(service);
    }

    @Test
    void rejectsInvalidSearchBeforeLoading() throws Exception {
        // 選択肢の範囲外や数値の桁あふれを、キャッシュ参照と通信の前に拒否します。
        for (String pair : List.of("sort=x", "direction=up", "size=10", "page=0", "page=-1",
                "page=9223372036854775808", "minAge=101", "minWeight=-1", "maxHeight=2.5", "teamId=0",
                "playerId=99999999999999999999", "position=ZZ", "positionMode=any", "batSide=A", "pitchHand=X",
                "name=" + "a".repeat(101), "name=x\ny", "league=MLB", "division=199", "number=1a", "country=xxx")) {
            String[] p = pair.split("=");
            mvc.perform(get(URL).param(p[0], p[1])).andExpect(status().isBadRequest());
        }
        for (String field : List.of("Age", "Weight", "Height")) {
            mvc.perform(get(URL).param("min" + field, "20").param("max" + field, "10"))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(get(URL).param("league", "AL").param("division", "204")).andExpect(status().isBadRequest());
        mvc.perform(get(URL).param("sort", "id", "age")).andExpect(status().isBadRequest());
        verifyNoInteractions(service, cache);
    }

    private String link(String html, String prefix) {
        // レンダリング結果からリンク先を取り出し、ブラウザーと同じ形で次の要求に渡します。
        var match = Pattern.compile("href=\"(" + Pattern.quote(prefix) + "[^\"]*)\"").matcher(html);
        assertTrue(match.find(), prefix);
        return match.group(1).replace("&amp;", "&");
    }

    @Test
    void roundTripsAllListFieldsThroughPlayerDetail() throws Exception {
        // 一覧の22項目を同時に指定し、日本語・予約文字・先頭ゼロを含む条件を検証します。
        var item = player(10, "Test", "選手 & + #");
        var loaded = result(State.FRESH, List.of(item));
        when(service.forTeam(any(), eq(false))).thenReturn(loaded);
        var request = get("/hub" + URL).contextPath("/hub")
                .param("season", "2025").param("name", "選手 & + #").param("teamId", "121")
                .param("league", "NL").param("division", "204").param("number", "00")
                .param("positionMode", "played").param("position", "TWP").param("batSide", "L")
                .param("pitchHand", "S").param("country", "code:Venezuela")
                .param("minAge", "30").param("maxAge", "32").param("minHeight", "190")
                .param("maxHeight", "195").param("minWeight", "90").param("maxWeight", "100")
                .param("playerId", "10").param("sort", "height").param("direction", "desc")
                .param("page", "1").param("size", "25");
        var list = mvc.perform(request).andExpect(status().isOk()).andReturn();
        String detailUrl = link(list.getResponse().getContentAsString(), "/hub/mlb/player/10?");
        assertFalse(detailUrl.contains("&teamId="));
        assertFalse(detailUrl.contains("refreshToken"));
        assertTrue(detailUrl.contains("listTeamId=121"));
        assertEquals(22, detailUrl.split("&list").length - 1);
        assertTrue(detailUrl.contains("listNumber=00"));
        assertTrue(detailUrl.contains("%26%20%2B%20%23"));

        // 詳細取得が失敗しても一覧の選択状態と確定条件を維持します。
        when(profiles.getPlayerProfile(10)).thenThrow(new IllegalStateException());
        when(profiles.getPlayerHittingYearByYear(10)).thenThrow(new IllegalStateException());
        when(profiles.getPlayerPitchingYearByYear(10)).thenThrow(new IllegalStateException());
        String detail = mvc.perform(get(URI.create(detailUrl)).contextPath("/hub"))
                .andExpect(status().isOk()).andExpect(model().attributeExists("errorMessage", "hittingErrorMessage",
                        "pitchingErrorMessage")).andReturn().getResponse().getContentAsString();
        assertTrue(detail.contains("← 選手一覧へ戻る"));
        assertTrue(detail.contains("is-active\" href=\"/hub/mlb/players\""));
        assertFalse(detail.contains("← 試合一覧へ戻る"));
        assertFalse(detail.contains("← チーム詳細へ戻る"));
        String back = link(detail, "/hub/mlb/players?");
        var restored = mvc.perform(get(URI.create(back)).contextPath("/hub")).andExpect(status().isOk())
                .andExpect(model().attribute("params", list.getModelAndView().getModel().get("params")))
                .andReturn();
        assertTrue(restored.getResponse().getContentAsString().contains("選手 &amp; + #"));
        verifyNoInteractions(teams, games);
    }

    @Test
    void returnsToCorrectedLastPageAndResolvesOnlyVisibleLogos() throws Exception {
        // 先頭25人の所属をページ外とし、補正後の最終ページで別の球団だけを参照します。
        var players = new ArrayList<MlbPlayerListItem>();
        for (int id = 26; id >= 2; id--) {
            players.add(player(id, "Player", null));
        }
        var eligible = new MlbPlayerTeamMembership(119, "Dodgers", "LAD", 104, 203,
                List.of("17"), Set.of("DH"), null, null, true, Set.of());
        var old = new MlbPlayerTeamMembership(120, "Former Name", "OLD", 104, 204,
                List.of("18"), Set.of("P"), null, null, false, Set.of());
        players.add(new MlbPlayerListItem(1, "Player", null, null, null, "TWP", Set.of("P", "DH"),
                null, null, null, null, null, List.of(eligible, old)));
        when(service.getSeason(2025)).thenReturn(result(State.FRESH, players));
        when(assets.teamLogo(119)).thenReturn(new AssetReference("/assets/images/teams/119/logos/x/primary.png", "", true));
        var list = mvc.perform(get(URL).param("season", "2025").param("sort", "id").param("direction", "desc")
                .param("page", "999").param("size", "25")).andExpect(status().isOk()).andReturn();
        String html = list.getResponse().getContentAsString();
        assertTrue(html.contains("Former Name"));
        assertTrue(html.contains(">OLD<"));
        assertTrue(html.contains("26～26件表示"));
        assertEquals(1, html.split("team-logo-table").length - 1);
        verify(assets).teamLogo(119);
        verify(assets, times(1)).teamLogo(anyLong());

        // 詳細を正常に表示し、補正済みのページ、並び順、件数を保持して一覧へ戻ります。
        when(profiles.getPlayerProfile(1)).thenReturn(new MlbPlayerProfile(1, "Player One", "17", "Dodgers",
                "TWP", "L", "R", "-", 30, "-", 193, 95, "-", 119L));
        String detailUrl = link(html, "/mlb/player/1?");
        assertTrue(detailUrl.contains("listPage=2"));
        String detail = mvc.perform(get(URI.create(detailUrl))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertTrue(detail.contains("Player One"));
        String back = link(detail, "/mlb/players?");
        mvc.perform(get(URI.create(back))).andExpect(status().isOk())
                .andExpect(model().attribute("params", list.getModelAndView().getModel().get("params")));
        verify(service, times(2)).getSeason(2025);
        verifyNoMoreInteractions(service);
    }

    @Test
    void rejectsBrokenReturnConditionsAndIgnoresThemOnExistingRoutes() throws Exception {
        // 復帰条件が不正でも詳細を表示し、一覧の初期URLだけを案内します。
        for (String query : List.of("", "&listSeason=1999", "&listSeason=2025&listPage=-1",
                "&listSeason=2025&listSort=id&listSort=age", "&listSeason=2025&listRedirect=https://example.org")) {
            String html = mvc.perform(get("/mlb/player/10?from=players" + query)).andExpect(status().isOk())
                    .andExpect(model().attribute("listReturn", URL)).andExpect(model().attributeExists("listWarning"))
                    .andReturn().getResponse().getContentAsString();
            assertTrue(html.contains("検索条件を復元できない"));
            assertFalse(html.contains("example.org"));
        }
        mvc.perform(get("/mlb/player/10?from=game&gamePk=123&listSeason=2025"))
                .andExpect(model().attributeDoesNotExist("listReturn", "listWarning"));
        verifyNoInteractions(service, cache);
    }
}
