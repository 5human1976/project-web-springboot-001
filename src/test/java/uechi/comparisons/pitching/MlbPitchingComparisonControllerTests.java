package uechi.comparisons.pitching;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.util.HtmlUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import uechi.*;
import uechi.assets.AssetReference;
import uechi.assets.MlbAssetModelAssembler;
import uechi.comparisons.pitching.MlbPitchingHistoryCache.*;
import uechi.rankings.pitching.*;
import uechi.rankings.pitching.MlbPitchingRankingCache.Result;
import uechi.rankings.pitching.MlbPitchingRankingCache.State;
import uechi.rankings.pitching.MlbPitchingSeasonData.GameType;

/**
 * 【ソースファイル名】
 * MlbPitchingComparisonControllerTests.java
 *
 * 【概要】
 * 模擬の年度成績と履歴を用い、投手比較の入力検証と画面・グラフの整合性を確認します。
 *
 * 【作成日】2026-12-22
 * 【最終更新日】2026-12-23
 *
 * @author masa
 * @version 1.0
 */
@WebMvcTest({MlbPitchingComparisonController.class, MlbController.class})
@Import({MlbPitchingComparisonService.class, MlbPitchingRadarService.class})
class MlbPitchingComparisonControllerTests {
    private static final String URL = "/mlb/comparisons/pitching";
    private static final Instant FETCHED = Instant.parse("2026-01-01T00:00:00Z");
    private static final String SPECIAL = "D'\"\\\n<&> </script><script>window.unexpected=true</script> 野球⚾";
    @Autowired MockMvc mvc;
    @Autowired JsonMapper json;
    @MockitoBean MlbPitchingRankingService rankings;
    @MockitoBean MlbPitchingHistoryService history;
    @MockitoBean MlbAssetModelAssembler assets;
    @MockitoBean MlbPlayerService profiles;
    @MockitoBean MlbGameService games;
    @MockitoBean MlbPostseasonService playoffs;
    @MockitoBean MlbStandingsService standings;
    @MockitoBean MlbTeamService teams;

    @BeforeEach
    void setup() {
        // 2020年を未登板とし、比較対象年度は履歴と異なる値を用意します。
        when(rankings.loadForComparison(anyInt(), any(), anyLong())).thenAnswer(i ->
                annual(i.getArgument(0), i.getArgument(1), State.FRESH));
        when(history.load(anyLong(), any(), any())).thenAnswer(i -> {
            int id = i.<Long>getArgument(0).intValue();
            return HistoryResult.of(new History(Map.of(2019, stats(id, 312), 2021, stats(id, 421),
                    2022, stats(id, 390), 2023, stats(id, 435), 2024, stats(id, 402), 2025, stats(id, 500)),
                    Set.of(), FETCHED, List.of()), false);
        });
    }

    private MlbPitchingStats stats(int id, Integer outs) {
        // 先発と救援の基準集団を作り、正常な勝利数ゼロと敗戦数の欠損を区別します。
        boolean relief = id == 3 || id > 25;
        return MlbPitchingStats.parse(json.readTree("""
                {"gamesPlayed":30,"gamesStarted":%d,"outs":%s,"earnedRuns":%d,"strikeOuts":%d,
                 "baseOnBalls":%d,"hits":%d,"homeRuns":%d,"wins":0,"saves":%d,"holds":2}
                """.formatted(relief ? 0 : 28, outs, 35 + id % 17, 145 + id % 13 * 6,
                        30 + id % 9, 113 + id % 21, 12 + id % 8, relief ? 15 : 0)));
    }

    private MlbPitchingRankingItem pitcher(int id, int year) {
        // 旧名称の所属と二刀流を含め、特殊文字の名前も候補として扱います。
        String name = switch (id) {
            case 1 -> "Yoshinobu Yamamoto";
            case 2 -> "Gerrit Cole";
            case 3 -> "Edwin Díaz";
            case 5 -> SPECIAL;
            default -> "Sample " + id;
        };
        Integer outs = switch (id) {
            case 1 -> year == 2025 ? 521 : 423;
            case 2 -> 567;
            case 4 -> null;
            case 6, 7, 8, 9, 10 -> List.of(0, 1, 2, 16, 232).get(id - 6);
            default -> 480;
        };
        var team = new MlbPitchingTeamMembership(119, "Los Angeles Dodgers", "LAD", 104, 203, true);
        if (id == 2) team = new MlbPitchingTeamMembership(147, "New York Yankees", "NYY", 103, 201, true);
        if (id == 3) team = new MlbPitchingTeamMembership(119, "Old Team", "OLD", 104, 203, false);
        return new MlbPitchingRankingItem(id, name, id == 1 ? "山本由伸" : null, year - 1997, "TWP", "L", "R",
                null, List.of(team), true, stats(id, outs));
    }

    private Result annual(int year, GameType type, State state) {
        // 不完全な母集団ではプロフィール不足も併発させます。
        boolean partial = state == State.PARTIAL;
        var items = IntStream.rangeClosed(1, 40).mapToObj(id -> pitcher(id, year)).toList();
        var data = new MlbPitchingSeasonData(new MlbPitchingSeasonData.Key(year, type), FETCHED,
                2026, items, Map.of(), List.of(), !partial,
                partial ? Set.of(MlbPitchingSeasonData.FetchIssue.PROFILE) : Set.of());
        return new Result(state, data, null, null);
    }

    private String page(String query, String preview) throws Exception {
        // 通常のテスト実行では出力せず、明示指定時だけブラウザー検証用HTMLを保存します。
        String html = mvc.perform(get("/hub" + URL + query).contextPath("/hub")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        if (Boolean.getBoolean("pitch.preview")) {
            Files.writeString(Files.createDirectories(Path.of("target/check182")).resolve(preview + ".html"), html);
        }
        return html;
    }

    private JsonNode chart(String html) {
        // ブラウザーと同様に属性のエスケープを解除してJSONの型と値を検証します。
        var matcher = Pattern.compile("data-chart=\"([^\"]+)\"").matcher(html);
        assertTrue(matcher.find());
        return json.readTree(HtmlUtils.htmlUnescape(matcher.group(1)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"seasonA=1999", "seasonB=9999", "gameType=X", "playerA=0", "playerB=-1",
            "playerB=1.5", "playerA=9223372036854775808", "playerA=01&playerB=1", "returnUrl=x", "playerA=1&playerA=2"})
    void invalid(String query) throws Exception {
        // 不正な指定はキャッシュへの問い合わせ前に拒否します。
        mvc.perform(get(URL + "?" + query)).andExpect(status().isBadRequest());
        verifyNoInteractions(rankings, history);
    }

    @Test
    void candidates() throws Exception {
        // 初期表示と片側選択時には履歴を要求せず、同年度の取得を共有します。
        String html = page("", "initial");
        assertTrue(html.contains("aria-current=\"page\">投手選手比較") && html.contains("/hub" + URL));
        assertTrue(html.contains("Yoshinobu Yamamoto 山本由伸") && html.contains("#1"));
        assertFalse(html.contains("chart.umd.min.js"));
        verify(rankings).loadForComparison(anyInt(), eq(GameType.R), anyLong());
        String changed = page("?seasonA=2024&seasonB=2025&gameType=P&playerA=1&playerB=", "candidates");
        assertFalse(changed.contains("data-chart="));
        verify(rankings, times(2)).loadForComparison(anyInt(), eq(GameType.P), anyLong());
        verifyNoInteractions(history);
    }

    @Test
    void normal() throws Exception {
        // 年度合算の投球回が表・棒・折れ線で一致し、未登板はnullになることを確認します。
        String html = page("?seasonA=2025&seasonB=2025&playerA=1&playerB=2", "normal");
        var data = chart(html);
        assertEquals(7, data.path("axes").size());
        assertEquals(2, data.path("lines").size());
        assertEquals(12, data.at("/lines/0/metrics").size());
        assertEquals(8, data.path("bars").size());
        assertEquals("173.2", data.at("/bars/4/a/text").asString());
        assertEquals(521, data.at("/lines/0/metrics/IP/6/outs").asInt());
        assertTrue(data.at("/lines/0/metrics/IP/1/value").isNull());
        String table = html.substring(html.indexOf("id=\"stats\""));
        assertEquals(28, Pattern.compile("<th scope=\"row\">").matcher(table).results().count());
        assertTrue(table.contains("<td>173.2</td>") && !table.contains("HR/9"));
        assertTrue(html.contains("/hub/vendor/chart.js/4.6.3/chart.umd.min.js"));
        assertEquals(2, Pattern.compile("class=\"comparison-player\"").matcher(html).results().count());
    }

    private String open(String url, String preview) throws Exception {
        // 生成されたURLをコンテキストパス込みで開き、任意のブラウザー確認用に保存します。
        String html = mvc.perform(get(java.net.URI.create(url)).contextPath("/hub")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        if (Boolean.getBoolean("pitch.navigation.preview")) {
            Files.writeString(Files.createDirectories(Path.of("target/check183")).resolve(preview + ".html"), html);
        }
        return html.replace("&amp;", "&");
    }

    private String backLink(String html) {
        // 他の復帰先との二重表示とサイドバーの選択状態を確認します。
        assertEquals(1, Pattern.compile("へ戻る").matcher(html).results().count());
        assertTrue(html.contains("class=\"app-nav-link is-active\" href=\"/hub" + URL + "\""));
        return Pattern.compile("href=\"([^\"]+)\" class=\"app-button app-button-secondary\">← 投手選手比較へ戻る")
                .matcher(html).results().findFirst().orElseThrow().group(1);
    }

    @ParameterizedTest
    @CsvSource({"normal,2025,2025,R,1,2", "different,2025,2023,R,1,2", "swapped,2023,2025,R,2,1",
            "same,2024,2025,R,1,1", "post,2024,2025,P,1,3"})
    void roundTrip(String name, int a, int b, String type, int left, int right) throws Exception {
        // 交換前後を含む各画面で、A・B両方の実リンクから復帰まで往復します。
        String url = "/hub" + URL + "?seasonA=" + a + "&seasonB=" + b + "&gameType=" + type
                + "&playerA=" + left + "&playerB=" + right;
        String html = open(url, name);
        var links = Pattern.compile("<a class=\"comparison-player\" href=\"([^\"]+)\">(.*?)</a>", Pattern.DOTALL)
                .matcher(html).results().toList();
        assertEquals(2, links.size());
        for (int i = 0; i < 2; i++) {
            int id = i == 0 ? left : right;
            var link = links.get(i);
            assertEquals("/hub/mlb/player/" + id + "?from=pitchingComparison&pcmpSeasonA=" + a + "&pcmpSeasonB="
                    + b + "&pcmpGameType=" + type + "&pcmpPlayerA=" + left + "&pcmpPlayerB=" + right, link.group(1));
            assertFalse(link.group(2).contains("team") || link.group(2).contains("<img"));
            if (id == 1) assertTrue(link.group(2).contains("山本由伸") && link.group(2).contains("Yoshinobu Yamamoto"));
            when(profiles.getPlayerProfile(id)).thenReturn(new MlbPlayerProfile(id, "Test", "17", "Team",
                    "P", "L", "R", "-", 30, "-", 193, 95, "-", 119L));
            String back = backLink(open(link.group(1), name + i));
            assertEquals(url, back);
            assertTrue(open(back, name + "-back").contains("id=\"stats\""));
        }
    }

    private static final String DETAIL = "/hub/mlb/player/1?from=pitchingComparison&pcmpSeasonA=2025"
            + "&pcmpSeasonB=2025&pcmpGameType=R&pcmpPlayerA=1";

    @ParameterizedTest
    @ValueSource(strings = {"", "&pcmpPlayerB=", "&pcmpPlayerB=0", "&pcmpPlayerB=-2", "&pcmpPlayerB=1",
            "&pcmpPlayerB=9223372036854775808", "&pcmpPlayerB=2&pcmpSeasonA=2024", "&pcmpPlayerB=2&gamePk=123",
            "&pcmpPlayerB=2&teamId=119", "&pcmpPlayerB=2&hitSeason=2025", "&pcmpPlayerB=2&listSeason=2025",
            "&pcmpPlayerB=2&pitchSeason=2025", "&pcmpPlayerB=2&cmpSeasonA=2025",
            "&pcmpPlayerB=2&returnUrl=https://example.org", "&pcmpPlayerB=%3Cscript%3E"})
    void invalidReturn(String suffix) throws Exception {
        // 欠損・混在・不正値からの復帰先を固定し、比較取得が呼ばれないことを確認します。
        String html = open(DETAIL + suffix, "invalid");
        assertEquals("/hub" + URL, backLink(html));
        assertFalse(html.contains("example.org") || html.contains("<script>"));
        verifyNoInteractions(rankings, history);
    }

    @Test
    void invalidIdentityYearOrType() throws Exception {
        // 年度範囲、区分、詳細IDと比較対象の一致を検証します。
        String url = DETAIL + "&pcmpPlayerB=2";
        for (String invalid : List.of(url.replace("2025", "1999"), url.replace("2025", "9999"),
                url.replace("2025", "abcd"), url.replace("Type=R", "Type=X"), url.replace("/1?", "/3?"))) {
            assertEquals("/hub" + URL, backLink(open(invalid, "invalid")));
        }
        mvc.perform(get(url + "&from=players").contextPath("/hub")).andExpect(status().isBadRequest());
        verifyNoInteractions(rankings, history);
    }

    @ParameterizedTest
    @ValueSource(strings = {"profile","hitting","pitching","all"})
    void failureKeepsReturn(String part) throws Exception {
        // 取得不能の組み合わせにかかわらず、詳細画面だけで復帰先を確定します。
        if (part.equals("all") || part.equals("profile")) {
            when(profiles.getPlayerProfile(1)).thenThrow(new IllegalStateException());
        }
        if (part.equals("all") || part.equals("hitting")) {
            when(profiles.getPlayerHittingYearByYear(1)).thenThrow(new IllegalStateException());
        }
        if (part.equals("all") || part.equals("pitching")) {
            when(profiles.getPlayerPitchingYearByYear(1)).thenThrow(new IllegalStateException());
        }
        String html = open(DETAIL + "&pcmpPlayerB=2", "failure-" + part);
        assertTrue(html.contains("取得に失敗"));
        assertEquals("/hub" + URL + "?seasonA=2025&seasonB=2025&gameType=R&playerA=1&playerB=2", backLink(html));
        verifyNoInteractions(rankings, history);
    }

    @Test
    void sharedHistoryAndSwap() throws Exception {
        // 同一投手の異年度比較と、年度・選手を組にした入れ替えを検証します。
        when(assets.teamLogo(119L)).thenReturn(new AssetReference("/assets/test.png", "", true));
        String same = page("?seasonA=2024&seasonB=2025&playerA=1&playerB=1", "same");
        assertTrue(same.contains("/hub/assets/test.png"));
        assertEquals(1, chart(same).path("lines").size());
        verify(assets).teamLogo(119L);
        verify(history).load(eq(1L), eq(GameType.R), any());
        String pair = page("?seasonA=2024&seasonB=2025&playerA=1&playerB=3&gameType=P", "post");
        String swapped = page("?seasonA=2025&seasonB=2024&playerA=3&playerB=1&gameType=P", "swap");
        assertEquals(chart(pair).at("/bars/4/b"), chart(swapped).at("/bars/4/a"));
        assertTrue(pair.contains("先発主体") && pair.contains("救援主体") && pair.contains("ポストシーズンは全軸が参考"));
        assertEquals(1, Pattern.compile("/hub/assets/test.png").matcher(pair).results().count());
        assertTrue(pair.contains("Old Team") && pair.contains("参考（少人数）"));
    }

    @Test
    void specialCharacters() throws Exception {
        // 文字列は実行可能な要素を作らず、エスケープ解除後も名前・ID・数値型を維持します。
        String html = page("?playerA=5&playerB=1", "special");
        assertFalse(html.contains("<script>window.unexpected"));
        var data = chart(html);
        assertEquals(SPECIAL, data.at("/labels/0/name").asString());
        assertTrue(data.at("/labels/0/id").isString() && data.at("/bars/4/a/value").isNumber());
    }

    @Test
    void missingOuts() throws Exception {
        // 共通軸が不足しても算出可能な評価明細と成績を残します。
        String html = page("?playerA=4&playerB=1", "missing");
        assertFalse(html.contains("id=\"radar\""));
        assertTrue(html.contains("共通の有効軸が3未満") && html.contains("投球回不明") && html.contains("K/BB"));
        assertTrue(chart(html).at("/bars/4/a/value").isNull());
    }

    @ParameterizedTest
    @ValueSource(ints = {6, 7, 8, 9, 10})
    void innings(int id) throws Exception {
        // 描画値とラベルを別々に検証し、ゼロ回の防御率は未算出にします。
        var data = chart(page("?seasonA=2025&seasonB=2025&playerA=" + id + "&playerB=1", "ip" + id));
        int outs = List.of(0, 1, 2, 16, 232).get(id - 6);
        assertEquals(outs / 3.0, data.at("/bars/4/a/value").asDouble());
        assertEquals(outs / 3 + "." + outs % 3, data.at("/lines/0/metrics/IP/6/text").asString());
        if (outs == 0) assertEquals("UNDEFINED", data.at("/bars/0/a/state").asString());
    }

    @Test
    void unavailableAndAbsent() throws Exception {
        // 正常不在と年度取得不能を分離し、履歴取得失敗時も年度成績を残します。
        assertTrue(page("?playerA=999", "absent").contains("候補にいません"));
        doReturn(new Result(State.UNAVAILABLE, null, null, "internal"))
                .when(rankings).loadForComparison(eq(2024), any(), anyLong());
        doReturn(HistoryResult.of(null, true)).when(history).load(anyLong(), any(), any());
        String html = page("?seasonA=2024&seasonB=2025&playerA=1&playerB=2", "failure");
        assertTrue(html.contains("投手候補を取得できません") && html.contains("年度履歴を取得できません"));
        assertFalse(html.contains("候補にいません") || html.contains("internal"));
        assertEquals("FAILED", chart(html).at("/bars/4/a/state").asString());
        assertEquals("189.0", chart(html).at("/bars/4/b/text").asString());
    }

    @Test
    void partialAndStale() throws Exception {
        // 年度の完全性不明と旧キャッシュの警告を統計上の参考評価から分離します。
        doReturn(annual(2024, GameType.R, State.PARTIAL)).when(rankings).loadForComparison(eq(2024), any(), anyLong());
        doReturn(annual(2025, GameType.R, State.STALE)).when(rankings).loadForComparison(eq(2025), any(), anyLong());
        String html = page("?seasonA=2024&seasonB=2025&playerA=1&playerB=2", "partial");
        assertTrue(html.contains("集団未確認・評価保留") && html.contains("プロフィール補完不足"));
        assertTrue(html.contains("旧データ") && html.contains("更新失敗") && !html.contains("id=\"radar\""));
    }
}
