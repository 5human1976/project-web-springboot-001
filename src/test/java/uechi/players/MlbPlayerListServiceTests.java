package uechi.players;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static uechi.players.MlbPlayerListCache.State.*;

import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.LongStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import tools.jackson.databind.json.JsonMapper;
import uechi.players.MlbPlayerListApiService.Failure;
import uechi.players.MlbPlayerListApiService.GameType;

/**
 * 【ソースファイル名】
 * MlbPlayerListServiceTests.java
 *
 * 【概要】
 * 固定応答を使用し、年度別選手の取得・補完・統合と通信制限を検証します。
 *
 * 【作成日】2026-12-16
 * 【最終更新日】2026-12-16
 *
 * @author masa
 * @version 1.0
 */
class MlbPlayerListServiceTests {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-02-01T00:00:00Z"), ZoneOffset.UTC);
    private static final String TEAMS = """
            {"teams":[{"id":1,"name":"Alpha","abbreviation":"ALP","league":{"id":103},"division":{"id":200}},
                      {"id":2,"name":"Beta"},{"id":3,"name":"Gamma"}]}
            """;
    private static final String PLAYERS = """
            {"people":[{"id":10,"fullName":"Shohei Ohtani","birthCountry":"Japan","birthDate":"1994-07-05",
              "primaryPosition":{"code":"Y"},"primaryNumber":"99","height":"6' 4\\"","weight":210,
              "batSide":{"code":"L"},"pitchHand":{"code":"R"},"currentTeam":{"id":3}},
              {"id":11,"fullName":"Other","birthCountry":"VEN","pitchHand":{"code":"S"}},
              {"id":99,"fullName":"Registered"}]}
            """;
    private static final String JAPANESE = """
            {"people":[{"id":10,"fullName":"翔平 大谷","firstName":"翔平","lastName":"大谷","lastFirstName":"大谷 翔平"},
                       {"id":11,"fullName":"Other"}]}
            """;
    private static final String MISSING = """
            {"people":[{"id":12,"fullName":"Post only","birthCountry":"Unknown","height":"5' 13\\"",
             "weight":-1,"birthDate":"2022-02-30","batSide":{"code":"R"},"pitchHand":{"code":"L"}}]}
            """;
    private static final String HISTORY = """
            {"people":[{"id":10,"stats":[
               {"group":{"displayName":"pitching"},"splits":[
                {"season":"2025","numTeams":2,"stat":{"gamesPlayed":3}},
                {"season":"2025","team":{"id":1},"stat":{"gamesPlayed":1}},
                {"season":"2025","team":{"id":2},"stat":{"gamesPlayed":2}}]},
               {"group":{"displayName":"fielding"},"splits":[
                {"season":"2025","team":{"id":1},"position":{"abbreviation":"DH"},"stat":{"gamesPlayed":2}}]}],
             "rosterEntries":[
               {"team":{"id":1},"startDate":"2025-01-01","endDate":"2025-04-01","jerseyNumber":"0"},
               {"team":{"id":1},"startDate":"2025-04-02","endDate":"2025-04-20","jerseyNumber":"8"},
               {"team":{"id":2},"startDate":"2025-05-01","endDate":"2025-10-01","jerseyNumber":"7"},
               {"team":{"id":2},"startDate":"2024-01-01","endDate":"2024-10-01","jerseyNumber":"9"},
               {"team":{"id":3},"startDate":"2025-01-01","endDate":"2025-02-01","jerseyNumber":"4"}]},
             {"id":11,"stats":[{"group":{"displayName":"fielding"},"splits":[
              {"season":"2025","team":{"id":1},"position":{"abbreviation":"C"},"stat":{"gamesPlayed":1}}]}]}]}
            """;
    private static final String ROSTER = """
            {"roster":[{"person":{"id":10},"jerseyNumber":"0"},{"person":{"id":10},"jerseyNumber":"00"},
                       {"person":{"id":10},"jerseyNumber":"0"},{"person":{"id":11},"jerseyNumber":""}]}
            """;
    private final List<String> requests = new ArrayList<>();
    private Function<String, String> responder = this::response;
    private MlbPlayerListApiService api;
    private MlbPlayerListService service;
    private HttpClient client;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setup() throws Exception {
        // 全HTTP要求を固定応答へ振り分け、実サーバーへの依存を排除します。
        client = mock(HttpClient.class);
        when(client.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenAnswer(call -> {
            HttpRequest request = call.getArgument(0);
            assertEquals("GET", request.method());
            assertEquals(Duration.ofSeconds(30), request.timeout().orElseThrow());
            String url = request.uri().toString();
            requests.add(url);
            String body = responder.apply(url);
            HttpResponse<String> reply = mock(HttpResponse.class);
            when(reply.statusCode()).thenReturn(body == null ? 503 : 200);
            when(reply.body()).thenReturn(body);
            return reply;
        });
        api = new MlbPlayerListApiService(client, new JsonMapper(), CLOCK);
        service = new MlbPlayerListService(api, new MlbPlayerListCache(CLOCK));
    }

    private String split(int id, int club, int count, String position, int games) {
        // 打席数がなくても試合数を判定できる成績を組み立てます。
        return """
                {"season":"2025","player":{"id":%d},"team":{"id":%d},"numTeams":%d,
                "position":{"abbreviation":"%s"},"stat":{"gamesPlayed":%d,"plateAppearances":0}}
                """.formatted(id, club, count, position, games);
    }

    private String group(String group, int total, String... rows) {
        // 実際の配列長と宣言件数を独立に設定します。
        return """
                {"group":{"displayName":"%s"},"totalSplits":%d,"splits":[%s]}
                """.formatted(group, total, String.join(",", rows));
    }

    private String stats(String... groups) {
        // 成績群の順序を固定せずに応答を用意します。
        return "{\"stats\":[" + String.join(",", groups) + "]}";
    }

    private String response(String url) {
        // 登録者、移籍、ポストシーズンのみの出場を含む年度を再現します。
        if (url.contains("teams?sportId")) {
            return url.endsWith("2026") ? TEAMS.replace("Alpha", "New Alpha").replace("Beta", " BETA ") : TEAMS;
        }
        if (url.contains("language=ja")) return JAPANESE;
        if (url.contains("/players?")) return PLAYERS;
        if (url.contains("/roster?")) return url.contains("teams/1/") ? ROSTER : "{\"roster\":[]}";
        if (url.contains("/people?")) {
            if (!url.contains("hydrate=")) return MISSING;
            if (url.contains("gameType=R")) return HISTORY;
            return """
                    {"people":[{"id":12,"stats":[{"group":{"displayName":"hitting"},"splits":[
                      {"season":"2025","team":{"id":2},"stat":{"gamesPlayed":1}}]}]},
                      {"id":11,"stats":[{"group":{"displayName":"pitching"},"splits":[
                      {"season":"2025","team":{"id":2},"stat":{"gamesPlayed":1}}]}]}]}
                    """;
        }
        if (url.contains("gameType=P")) {
            return stats(group("pitching", 1, split(11, 2, 1, "SS", 1)), group("fielding", 0),
                    group("hitting", 1, split(12, 2, 1, "X", 1)));
        }
        return stats(group("pitching", 1, split(10, 2, 2, "TWP", 3)),
                group("hitting", 1, split(99, 3, 1, "X", 0)),
                group("fielding", 2, split(10, 1, 1, "DH", 2), split(11, 1, 1, "C", 1)));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void deadlineBetweenRostersCannotPublishIncompleteSeasonAsFresh(boolean hasPrevious) {
        // 取得期限に達する前の正常データがある場合と、初回取得の場合を比較します。
        var now = new java.util.concurrent.atomic.AtomicReference<>(CLOCK.instant());
        Clock clock = mock(Clock.class);
        when(clock.instant()).thenAnswer(call -> now.get());
        service = new MlbPlayerListService(new MlbPlayerListApiService(client, new JsonMapper(), clock),
                new MlbPlayerListCache(CLOCK));
        var previous = hasPrevious ? service.getSeason(2025).data() : null;
        requests.clear();

        // 最初のロスターが正常応答を返す瞬間に期限に達し、次球団の取得が省略される状況を再現します。
        responder = url -> {
            if (url.contains("/roster?")) {
                now.set(CLOCK.instant().plusSeconds(120));
            }
            return response(url);
        };
        var result = service.refresh(2025);
        assertEquals(1, requests.stream().filter(url -> url.contains("/roster?")).count());
        assertEquals(hasPrevious ? STALE : PARTIAL, result.state());
        if (hasPrevious) {
            assertSame(previous, result.data());
        } else {
            assertFalse(result.data().complete());
            assertTrue(result.warnings().contains("通信制限または取得期限により一部の情報を取得できません。"));
        }
    }

    @Test
    void joinsBothGameTypesAndExcludesRegistrationOnly() {
        // 打席なしの捕手とポストシーズン限定の選手を含め、登録だけの選手を除外します。
        var result = service.getSeason(2025);
        assertEquals(FRESH, result.state(), result.warnings().toString());
        var players = result.data().players();
        assertEquals(List.of(10L, 11L, 12L), players.stream().map(MlbPlayerListItem::playerId).toList());
        assertEquals("Post only", players.getLast().fullName());
        assertTrue(players.getLast().playedPositions().isEmpty());
        assertEquals(2, requests.stream().filter(u -> u.contains("group=hitting,pitching,fielding")).count());
        assertEquals(2, requests.stream().filter(u -> u.contains("rosterType=fullSeason")).count());
        assertTrue(requests.stream().anyMatch(u -> u.endsWith("personIds=12")));
    }

    @Test
    void verifiesTeamsNumbersAndPositionsAcrossGroups() {
        // 合算の代表IDや登録だけの球団を採用せず、出場球団ごとの位置と番号を検証します。
        var players = service.getSeason(2025).data().players();
        var first = players.getFirst();
        assertEquals("TWP", first.primaryPosition());
        assertEquals(Set.of("P", "DH"), first.playedPositions());
        assertEquals(2, first.memberships().size());
        var a = first.memberships().getFirst();
        var b = first.memberships().getLast();
        assertEquals(1, a.teamId());
        assertFalse(a.logoEligible());
        assertTrue(b.logoEligible());
        assertEquals(List.of("0", "00", "8"), a.jerseyNumbers());
        assertEquals(Set.of("8"), a.provisionalNumbers());
        assertEquals(Set.of("P"), b.playedPositions());
        assertEquals(List.of("7"), b.jerseyNumbers());
        assertTrue(b.numbersProvisional());
        assertNull(b.firstPlayedDate());
        assertEquals(Set.of("C"), players.get(1).memberships().getFirst().playedPositions());
        assertEquals(Set.of("P"), players.get(1).memberships().getLast().playedPositions());
        assertTrue(players.get(1).memberships().getFirst().jerseyNumbers().isEmpty());
    }

    @Test
    void convertsProfilesAtSeasonEndWithoutInventingNames() {
        // 年末年齢、単位変換、日本語姓名、投打、出生国の表記を検証します。
        var data = service.getSeason(2025).data();
        var p = data.players().getFirst();
        assertEquals("大谷 翔平", p.japaneseName());
        assertEquals(31, p.age());
        assertEquals(193, p.heightCm());
        assertEquals(95, p.weightKg());
        assertEquals("L", p.batSide());
        assertEquals("R", p.pitchHand());
        assertEquals("S", data.players().get(1).pitchHand());
        assertNull(data.players().get(1).japaneseName());
        assertEquals("ベネズエラ", data.options().countries().get("Venezuela"));
        assertEquals("Unknown", data.options().countries().get("Unknown"));
        var last = data.players().getLast();
        assertEquals("L", last.pitchHand());
        assertNull(last.age());
        assertNull(last.heightCm());
        assertNull(last.weightKg());
        assertNull(last.japaneseName());
    }

    @Test
    void removesUncorroboratedConflictAndDisablesUnverifiedLogo() {
        // 一致のない番号の混在と現行名称取得失敗時の誤表示を防止します。
        responder = url -> url.endsWith("season=2026") ? null :
                url.contains("teams/2/roster") ? ROSTER : response(url);
        var result = service.getSeason(2025);
        assertEquals(PARTIAL, result.state());
        var club = result.data().players().getFirst().memberships().getLast();
        assertEquals(List.of("0", "00"), club.jerseyNumbers());
        assertFalse(club.logoEligible());
    }

    @Test
    void refusesReplacementWhenTransferCannotBeVerified() {
        // 球団数が一致しても元の球団IDが含まれなければ旧正常データを保持します。
        var data = service.getSeason(2025).data();
        responder = url -> url.contains("hydrate=") && url.contains("gameType=R")
                ? HISTORY.replace("\"id\":2", "\"id\":3") : response(url);
        var result = service.refresh(2025);
        assertEquals(STALE, result.state());
        assertSame(data, result.data());
    }

    @Test
    void rejectsBrokenJsonAndKeepsOldDataOnMandatoryFailure() {
        // 正常取得後に必須応答が破損しても、正常なキャッシュを更新しないことを確認します。
        var previous = service.getSeason(2025).data();
        responder = url -> "{broken";
        assertSame(previous, service.refresh(2025).data());
        assertEquals(STALE, service.getSeason(2025).state());
    }

    @Test
    void missingPositionDoesNotRemovePlayer() {
        // 守備位置が未設定の場合は、球団と出場だけを保持します。
        responder = url -> response(url).replace("\"abbreviation\":\"C\"", "\"abbreviation\":null");
        var player = service.getSeason(2025).data().players().get(1);
        assertEquals(11L, player.playerId());
        assertTrue(player.memberships().getFirst().playedPositions().isEmpty());
        assertEquals(Set.of("P"), player.playedPositions());
    }

    @Test
    void protectsNestedCollections() {
        // コピー元と取得結果の両方向から変更できないことを確認します。
        var mutable = new ArrayList<>(List.of("0"));
        var club = new MlbPlayerTeamMembership(1, "A", null, null, null, mutable, Set.of("P"),
                null, null, true, Set.of());
        mutable.clear();
        assertEquals(List.of("0"), club.jerseyNumbers());
        assertThrows(UnsupportedOperationException.class, () -> club.playedPositions().clear());
        var data = service.getSeason(2025).data();
        assertThrows(UnsupportedOperationException.class, () -> data.options().countries().clear());
        assertThrows(UnsupportedOperationException.class, () -> data.players().getFirst().memberships().clear());
    }

    private String firstPage() {
        // 単独群での再取得が必要な混合応答を作成します。
        return stats(group("hitting", 2, split(1, 1, 1, "C", 1)), group("pitching", 0), group("fielding", 0));
    }

    @Test
    void pagesOnlyIncompleteGroupFromOffsetZero() {
        // 混合応答の順序を信用せず、単独群の0行目から再開します。
        responder = url -> url.contains("offset=") ? stats(group("hitting", 2,
                split(url.endsWith("offset=0") ? 1 : 2, 1, 1, "C", 1))) : firstPage();
        assertEquals(2, api.new Session().stats(2025, GameType.R).size());
        assertEquals(3, requests.size());
        assertTrue(requests.getLast().endsWith("offset=1"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"duplicate", "empty", "changed", "excess"})
    void stopsBrokenPages(String issue) {
        // ページ反復・途中空・総数変更・行数超過のいずれでも異常終了します。
        String row = split(1, 1, 1, "C", 1);
        responder = url -> {
            if (!url.contains("offset=")) return firstPage();
            if (url.endsWith("offset=0")) return stats(group("hitting", 2, row));
            return stats(switch (issue) {
                case "empty" -> group("hitting", 2);
                case "changed" -> group("hitting", 3, row);
                case "excess" -> group("hitting", 2, row, row);
                default -> group("hitting", 2, row);
            });
        };
        assertThrows(Failure.class, () -> api.new Session().stats(2025, GameType.R));
        assertEquals(3, requests.size());
    }

    @Test
    void acceptsOnlyExplicitZeroForCurrentYear() {
        // 正常な空シーズンと群欠落を区別し、過去年の突然の空応答を拒否します。
        responder = url -> url.contains("/stats?") ? stats(group("fielding", 0), group("hitting", 0),
                group("pitching", 0)) : response(url);
        assertEquals(FRESH, service.getSeason(2026).state());
        assertEquals(UNAVAILABLE, service.getSeason(2025).state());
        responder = url -> url.contains("/stats?") ? stats(group("fielding", 0)) : response(url);
        assertEquals(STALE, service.refresh(2026).state());
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "\"1\"", "-1", "1.0", "missing"})
    void rejectsInvalidGames(String invalid) {
        // 欠損・文字列・負数・小数を正常な0試合に置換しないことを確認します。
        responder = url -> url.contains("/stats?") ? ("missing".equals(invalid)
                ? response(url).replace("gamesPlayed", "missing")
                : response(url).replace("\"gamesPlayed\":3", "\"gamesPlayed\":" + invalid)) : response(url);
        assertEquals(UNAVAILABLE, service.getSeason(2025).state());
    }

    @ParameterizedTest
    @ValueSource(strings = {"[]", "[{\"id\":1},{\"id\":1}]", "[{\"id\":2}]", "[{\"id\":\"1\"}]"})
    void rejectsBadBatch(String body) {
        // 不足、重複、要求外、不正型をそれぞれ検証します。
        responder = url -> "{\"people\":" + body + "}";
        assertThrows(Failure.class, () -> api.new Session().people(List.of(1L), 2025, null));
    }

    @Test
    void splitsAt250Ids() {
        // 251人の出場データからプロフィール補完の要求を2件に分割します。
        var rows = LongStream.rangeClosed(100, 350).mapToObj(i -> split((int) i, 1, 1, "X", 1))
                .toArray(String[]::new);
        responder = url -> {
            if (url.contains("/stats?")) return stats(group("fielding", 0), group("pitching", 0),
                    url.contains("gameType=R") ? group("hitting", 251, rows) : group("hitting", 0));
            if (url.contains("personIds=")) return null;
            return response(url);
        };
        var result = service.getSeason(2025);
        assertEquals(PARTIAL, result.state());
        assertEquals(251, result.data().players().size());
        assertEquals(List.of(250, 1, 250, 1), requests.stream().filter(u -> u.contains("personIds="))
                .map(u -> u.split("personIds=")[1].split("&")[0].split(",").length).toList());
    }

    @ParameterizedTest
    @ValueSource(strings = {"120", "Sun, 1 Feb 2026 00:02:00 GMT", "invalid", ""})
    @SuppressWarnings("unchecked")
    void throttlesAcrossYearsAndManualRefresh(String value) throws Exception {
        // 手動更新や対象年度の変更でもRetry-Afterを回避できないことを確認します。
        Clock clock = mock(Clock.class);
        Instant start = CLOCK.instant();
        when(clock.instant()).thenReturn(start);
        HttpResponse<String> reply = mock(HttpResponse.class);
        when(reply.statusCode()).thenReturn(429);
        when(reply.headers()).thenReturn(HttpHeaders.of(value.isEmpty() ? Map.of() :
                Map.of("Retry-After", List.of(value)), (k, v) -> true));
        reset(client);
        when(client.send(any(), any(HttpResponse.BodyHandler.class))).thenReturn(reply);
        api = new MlbPlayerListApiService(client, new JsonMapper(), clock);
        service = new MlbPlayerListService(api, new MlbPlayerListCache(CLOCK));
        assertEquals(UNAVAILABLE, service.getSeason(2025).state());
        int delay = value.isEmpty() || value.equals("invalid") ? 60 : 120;
        when(clock.instant()).thenReturn(start.plusSeconds(delay - 1));
        assertEquals(UNAVAILABLE, service.refresh(2026).state());
        verify(client, times(1)).send(any(), any(HttpResponse.BodyHandler.class));
        when(clock.instant()).thenReturn(start.plusSeconds(delay));
        service.refresh(2026);
        verify(client, times(2)).send(any(), any(HttpResponse.BodyHandler.class));
    }

    @Test
    void checksTeamBeforeProfilesAndReusesSnapshotAcrossSearches() {
        // 初見の不正球団では球団マスタだけを取得し、後続の正常要求を抑止しないことを確認します。
        var invalid = MlbPlayerSearchCondition.parse(Map.of("teamId", new String[] {"999"}), 2025, false);
        assertThrows(MlbPlayerListCache.InvalidTeam.class, () -> service.forTeam(invalid, false));
        assertEquals(1, requests.size());
        assertTrue(requests.getFirst().contains("teams?sportId"));

        // 絞り込み、整列、ページ移動で同じ年度の取得結果を使い、所属情報も保持します。
        var valid = MlbPlayerSearchCondition.parse(Map.of("teamId", new String[] {"1"}), 2025, false);
        var loaded = service.forTeam(valid, false);
        assertEquals(FRESH, loaded.state());
        int calls = requests.size();
        var data = loaded.data();
        var q = MlbPlayerSearchCondition.parse(Map.of("teamId", new String[] {"1"}, "number", new String[] {"00"},
                "sort", new String[] {"number"}, "page", new String[] {"2"}), 2025, false);
        var result = MlbPlayerListResult.search(service.forTeam(q, false).data(), q);
        assertEquals(1, result.count());
        assertEquals(2, result.players().getFirst().memberships().size());
        assertSame(data, service.getSeason(2025).data());
        assertThrows(MlbPlayerListCache.InvalidTeam.class, () -> service.forTeam(invalid, true));
        assertEquals(calls, requests.size());
    }
}
