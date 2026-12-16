package uechi.players;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * 【ソースファイル名】
 * MlbPlayerSearchTests.java
 *
 * 【概要】
 * 複数球団の照合、代表値の比較順とページ境界を年度別の固定データで検証します。
 *
 * 【作成日】2026-12-16
 * 【最終更新日】2026-12-16
 *
 * @author masa
 * @version 1.0
 */
class MlbPlayerSearchTests {
    private final MlbPlayerTeamMembership alpha = club(1, "Alpha", "00", "P");
    private final MlbPlayerTeamMembership zulu = club(2, "Zulu", "31", "DH");
    private final MlbPlayerListItem first = new MlbPlayerListItem(2, "Aaron", "大谷 翔平", null, 9,
            "P", Set.of("DH", "P"), "R", "L", 99, 9, "USA", List.of(zulu, alpha));
    private final MlbPlayerListItem second = new MlbPlayerListItem(10, "Bob", null, null, 20,
            "C", Set.of("C"), "L", "S", 180, 100, "VEN", List.of(club(1, "Beta", "2", "C")));
    private final MlbPlayerListItem missing = new MlbPlayerListItem(1, null, null, null, null,
            null, Set.of(), null, null, null, null, null, List.of());
    private final List<MlbPlayerListItem> all = List.of(second, missing, first);

    private MlbPlayerTeamMembership club(int id, String name, String number, String... positions) {
        // 異なるリーグに所属する2球団を用意します。
        return new MlbPlayerTeamMembership(id, name, name, id == 1 ? 103 : 104, id == 1 ? 200 : 204,
                List.of(number), Set.of(positions), null, null, true, Set.of());
    }

    @ParameterizedTest
    @CsvSource({
            "TWP, P/DH,    true",
            "TWP, P/RF,    true",
            "2B,  P/DH/2B, false",
            "3B,  P/3B,    false",
            "TWP, P,       false",
            "TWP, DH,      false"
    })
    void playedTwpRequiresPrimaryTwpAndBothRoles(String primary, String played, boolean expected) {
        // 同じ選手IDと球団で主位置と出場実績だけを変え、臨時登板した野手を除外します。
        var team = club(1, "Alpha", "7", played.split("/"));
        var player = new MlbPlayerListItem(7, "Example", null, null, null, primary, team.playedPositions(),
                null, null, null, null, null, List.of(team));
        var result = find(List.of(player), "teamId=1&positionMode=played&position=TWP");
        assertEquals(expected ? List.of(player) : List.of(), result.players());
    }

    @Test
    void playedTwpDoesNotCombineRolesAcrossTeams() {
        // 主TWPでも投手とDHの出場球団が異なる場合は、球団指定なしでも除外します。
        var player = new MlbPlayerListItem(7, "Example", null, null, null, "TWP", Set.of("P", "DH"),
                null, null, null, null, null, List.of(alpha, zulu));
        assertEquals(0, find(List.of(player), "position=TWP").count());
    }

    @Test
    void primaryTwpDoesNotRequireBothRoles() {
        // 主位置検索では投手のみの主TWPを含め、主位置が投手の選手を除外します。
        var player = new MlbPlayerListItem(7, "Example", null, null, null, "TWP", Set.of("P"),
                null, null, null, null, null, List.of(alpha));
        assertEquals(List.of(player), find(List.of(first, player), "positionMode=primary&position=TWP").players());
    }

    private MlbPlayerListResult find(List<MlbPlayerListItem> items, String query) {
        // 年度全体の選手と国名を入力し、画面と同じ条件検証を通して検索します。
        var params = new LinkedHashMap<String, String[]>();
        for (String pair : query.split("&")) {
            if (!pair.isEmpty()) {
                String[] parts = pair.split("=", 2);
                params.put(parts[0], new String[] {parts[1]});
            }
        }
        var options = new MlbPlayerSeasonData.Options(List.of(), List.of(), List.of(),
                Map.of("USA", "アメリカ", "Venezuela", "ベネズエラ"));
        var data = new MlbPlayerSeasonData(2025, Instant.EPOCH, items, List.of(), true, 2026, options);
        return MlbPlayerListResult.search(data, MlbPlayerSearchCondition.parse(params, 2025, false));
    }

    @Test
    void appliesAllConditionsToOneMembershipAndKeepsFullRow() {
        // 全角英字・日本語と両端を含む数値範囲、同一球団内の複合条件を確認します。
        String q = "name=　ＡＡr &league=AL&division=200&teamId=1&number=00&position=P&minAge=9&maxAge=9"
                + "&batSide=R&pitchHand=L&minHeight=99&maxHeight=99&minWeight=9&maxWeight=9&country=code:USA&playerId=2";
        assertEquals(List.of(first), find(all, q).players());
        assertEquals(List.of(zulu, alpha), first.memberships());
        assertEquals(List.of(first), find(all, "name=谷 翔").players());
        assertEquals(List.of(second), find(all, "pitchHand=S&country=code:Venezuela").players());
        assertEquals(List.of(first), find(all, "position=DH").players());
        assertEquals(List.of(first), find(all, "positionMode=primary&position=P&teamId=2").players());
        assertEquals(List.of(second), find(all, "position=fielder").players());
        for (String bad : List.of("teamId=1&number=31", "league=NL&position=P", "division=200&position=DH",
                "position=TWP", "number=0", "positionMode=primary&position=DH", "minWeight=101",
                "minHeight=181", "maxAge=0", "minAge=21", "name=Bob&playerId=2")) {
            assertEquals(0, find(all, bad).count(), bad);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"name", "team", "number", "primaryPosition", "playedPosition", "age",
            "batSide", "pitchHand", "height", "weight", "country", "id"})
    void sortsBothWaysAndKeepsMissingLast(String sort) {
        // 代表値を固定して非欠損だけを反転し、IDでは指定方向の数値順にします。
        assertEquals(sort.equals("id") ? List.of(missing, first, second) : List.of(first, second, missing),
                find(all, "sort=" + sort).players());
        assertEquals(List.of(second, first, missing), find(all, "sort=" + sort + "&direction=desc").players());
        assertEquals(List.of(second, missing, first), all);
    }

    @Test
    void distinguishesZerosAndBreaksNumericTiesById() {
        // 検索では文字列を区別し、数値比較の同値は降順でも選手ID昇順にします。
        var zero = new MlbPlayerListItem(3, "Aaron", null, null, 9, "TWP", Set.of("P", "DH"),
                "S", "R", null, null, null, List.of(new MlbPlayerTeamMembership(1, "Beta", "B", 103, 200,
                        List.of("0", "12345678901234567890"), Set.of("P", "DH"), null, null, true, Set.of("0"))));
        var items = List.of(zero, first);
        assertEquals(List.of(zero), find(items, "number=0&batSide=S&position=TWP").players());
        assertEquals(List.of(first), find(items, "number=00").players());
        for (String sort : List.of("number", "age", "name")) {
            assertEquals(List.of(first, zero), find(items, "sort=" + sort + "&direction=desc").players());
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 25, 26, 50, 51, 100, 101})
    void correctsPageBeforeComputingBounds(int count) {
        // 件数境界とlong最大ページで表示範囲と選手IDを照合します。
        var items = IntStream.rangeClosed(1, count).mapToObj(id -> new MlbPlayerListItem(id, "Same", null,
                null, null, null, Set.of(), null, null, null, null, null, List.of())).toList();
        assertEquals(Math.min(50, count), find(items, "").players().size());
        for (int size : List.of(25, 50, 100)) {
            var result = find(items, "size=" + size + "&page=" + Long.MAX_VALUE);
            assertEquals((count + size - 1) / size, result.pages());
            assertEquals(Math.max(1, result.pages()), result.page());
            assertEquals(count, result.to());
            assertEquals(count == 0 ? 0 : ((count - 1) / size) * size + 1, result.from());
            assertEquals(items.subList(Math.max(0, result.from() - 1), count), result.players());
        }
    }
}
