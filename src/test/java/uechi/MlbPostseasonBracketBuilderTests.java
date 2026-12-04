package uechi;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * 【ソースファイル名】
 * MlbPostseasonBracketBuilderTests.java
 *
 * 【概要】
 * 正規化済みのシリーズを使い、表示位置、接続先の一意性とワールドシリーズ優勝表示を検証します。
 *
 * 【作成日】2026-12-04
 * 【最終更新日】2026-12-04
 *
 * @author masa
 * @version 1.0
 */
class MlbPostseasonBracketBuilderTests {
    private static final int SEASON = 2025;

    @Test
    void placesAllRoundsAndFollowsWinnersInsteadOfInputOrder() {
        // 左右のWCとDSを入力順と異なる段に配置する対戦データを用意します。
        var input = new ArrayList<>(List.of(
                series("af1", "AL", "F", 1L, 2L, 1L),
                series("af2", "AL", "F", 3L, 4L, 3L),
                series("ad1", "AL", "D", 5L, 1L, 5L),
                series("ad2", "AL", "D", 6L, 3L, 6L),
                series("al", "AL", "L", 6L, 5L, 5L),
                series("nf1", "NL", "F", 11L, 12L, 11L),
                series("nf2", "NL", "F", 13L, 14L, 13L),
                series("nd1", "NL", "D", 15L, 11L, 15L),
                series("nd2", "NL", "D", 16L, 13L, 16L),
                series("nl", "NL", "L", 16L, 15L, 16L),
                series("w", "WS", "W", 5L, 16L, 16L)));
        var original = List.copyOf(input);
        var bracket = MlbPostseasonBracketBuilder.build(SEASON, input);

        // 全カードと接続が表示順の元データを変更せず再現できることを確認します。
        assertEquals(original, input);
        assertEquals(bracket, MlbPostseasonBracketBuilder.build(SEASON, input));
        assertEquals(List.of("af2", "af1", "ad2", "ad1", "al", "w", "nl", "nd2", "nd1", "nf2", "nf1"),
                bracket.cards().stream().map(card -> card.series().getApiSeriesId()).toList());
        assertEquals(List.of(1, 1, 3, 3, 5, 7, 9, 11, 11, 13, 13),
                bracket.cards().stream().map(MlbPostseasonBracket.Card::column).toList());
        assertEquals(List.of(3, 4, 3, 4, 3, 3, 3, 3, 4, 3, 4),
                bracket.cards().stream().map(MlbPostseasonBracket.Card::row).toList());
        assertEquals(Map.of("af1", "ad1", "af2", "ad2", "ad1", "al", "ad2", "al", "al", "w",
                "nf1", "nd1", "nf2", "nd2", "nd1", "nl", "nd2", "nl", "nl", "w"),
                bracket.connections().stream().collect(java.util.stream.Collectors.toMap(
                        link -> link.source().series().getApiSeriesId(), link -> link.target().series().getApiSeriesId())));
        assertEquals("Team 16", bracket.championName());
        assertTrue(bracket.unplaced().isEmpty());
    }

    @Test
    void followsIdsEvenWhenNamesDifferOrMatchAnotherTeam() {
        // 接続できるIDには別名を与え、同名の別チームには異なるIDを与えます。
        var source = series("wc", "AL", "F", 1L, 2L, 1L);
        var sameName = new MlbPostseasonSeries(SEASON, "same-name", "D", "AL", "DS",
                9L, source.getTeam1Name(), 3L, "Other", List.of());
        var sameId = new MlbPostseasonSeries(SEASON, "same-id", "D", "AL", "DS",
                1L, "Different name", 4L, "Other", List.of());
        var bracket = MlbPostseasonBracketBuilder.build(SEASON, List.of(source, sameName, sameId));

        // 進行中のシリーズでも参加IDが一致する位置にだけ接続します。
        var link = assertDoesNotThrow(() -> bracket.connections().getFirst());
        assertEquals(1, bracket.connections().size());
        assertSame(sameId, link.target().series());
        assertEquals(link.target().row(), link.source().row());
    }

    @ParameterizedTest
    @CsvSource({
        "1, 2, , false",
        "1, 2, 1, true",
        "1, 2, 9, false",
        "1, 1, 1, false",
        "0, 2, 0, false"
    })
    void doesNotHighlightOrConnectAnUnverifiedWinner(Long first, Long second, Long winner, boolean uncertain) {
        // 勝数に差があっても確認できない勝者は表示・接続に使わないことを確認します。
        var source = new MlbPostseasonSeries(SEASON, "wc", "F", "AL", "WC", first, "Team A",
                second, "Team B", List.of(), 2, 0, winner, "Team A", uncertain);
        var bracket = MlbPostseasonBracketBuilder.build(SEASON, List.of(source, series("ds", "AL", "D", 1L, 3L, 1L)));
        assertNull(bracket.cards().getFirst().winnerId());
        assertTrue(bracket.connections().isEmpty());
    }

    @ParameterizedTest
    @CsvSource({
        "1, 3, NL, D, 2025",
        "1, 3, AL, D, 2024",
        "1, 3, AL, L, 2025",
        "1, 3, AL, X, 2025",
        "1, 3, UNKNOWN, D, 2025",
        "1, , AL, D, 2025",
        "1, 1, AL, D, 2025",
        "3, 4, AL, D, 2025"
    })
    void refusesMissingOrUnrelatedTarget(Long first, Long second, String league, String type, int year) {
        // 年度・ラウンド・リーグ・参加チームのどれかを確認できない場合は線を表示しません。
        var source = series("wc", "AL", "F", 1L, 2L, 1L);
        var target = new MlbPostseasonSeries(year, "next", type, league, type, first, "Team A",
                second, "Team B", List.of());
        assertTrue(MlbPostseasonBracketBuilder.build(SEASON, List.of(source, target)).connections().isEmpty());
    }

    @Test
    void refusesAmbiguousTargetsAndMultipleSourcesForTheSameSlot() {
        // 接続先が複数ある場合と、同じ参加枠を複数の接続元が取り合う場合を用意します。
        var wc = series("wc", "AL", "F", 1L, 2L, 1L);
        var otherWc = series("wc-2", "AL", "F", 1L, 3L, 1L);
        var ds = series("ds", "AL", "D", 1L, 4L, 1L);
        var otherDs = series("ds-2", "AL", "D", 1L, 5L, 1L);
        for (var input : List.of(List.of(wc, ds, otherDs), List.of(wc, otherWc, ds))) {
            assertTrue(MlbPostseasonBracketBuilder.build(SEASON, input).connections().isEmpty());
        }
    }

    @Test
    void keepsUnplacedSeriesAndNeverConnectsAcrossMissingRounds() {
        // 欠損したラウンド、配置枠超過、未知リーグ、未知ラウンドを含む部分データを用意します。
        var wc = series("wc", "AL", "F", 1L, 2L, 1L);
        var wc2 = series("wc-2", "AL", "F", 3L, 4L, 3L);
        var overflow = series("wc-extra", "AL", "F", 5L, 6L, 5L);
        var unknownLeague = series("bad-league", "UNKNOWN", "D", 1L, 3L, 1L);
        var unknownRound = series("bad-round", "AL", "X", 1L, 3L, 1L);
        var cs = series("cs", "AL", "L", 1L, 3L, 1L);
        var bracket = MlbPostseasonBracketBuilder.build(SEASON, List.of(wc, wc2, overflow, unknownLeague, unknownRound, cs));
        assertEquals(List.of(overflow, unknownLeague, unknownRound), bracket.unplaced());
        assertEquals(List.of(wc, wc2, cs), bracket.cards().stream().map(MlbPostseasonBracket.Card::series).toList());
        assertTrue(bracket.connections().isEmpty());
        assertNull(bracket.championName());
    }

    @Test
    void refusesConnectionsWithMissingSourceTeamAndContestedWorldSeriesSlot() {
        // 欠損した参加チームと、両リーグから同じWS枠を要求するデータを確認します。
        var incomplete = series("wc", "AL", "F", 1L, null, 1L);
        var ds = series("ds", "AL", "D", 1L, 2L, 1L);
        assertTrue(MlbPostseasonBracketBuilder.build(SEASON, List.of(incomplete, ds)).connections().isEmpty());

        var al = series("al", "AL", "L", 1L, 2L, 1L);
        var nl = series("nl", "NL", "L", 1L, 3L, 1L);
        var ws = series("ws", "WS", "W", 1L, 4L, null);
        assertTrue(MlbPostseasonBracketBuilder.build(SEASON, List.of(al, nl, ws)).connections().isEmpty());
    }

    @Test
    void leavesChampionUnconfirmedWithoutOneVerifiedWorldSeriesWinner() {
        // 空データ、未決着、不一致の勝者、集計矛盾、WSの重複で優勝表示を抑制します。
        var empty = MlbPostseasonBracketBuilder.build(SEASON, List.of());
        assertTrue(empty.cards().isEmpty());
        assertTrue(empty.connections().isEmpty());
        assertTrue(empty.unplaced().isEmpty());
        assertNull(empty.championName());

        var ongoing = series("ws", "WS", "W", 1L, 2L, null);
        var invalidWinner = series("ws", "WS", "W", 1L, 2L, 3L);
        var uncertain = new MlbPostseasonSeries(SEASON, "ws", "W", "WS", "WS",
                1L, "Team 1", 2L, "Team 2", List.of(), 4, 1, 1L, "Team 1", true);
        var confirmed = series("ws", "WS", "W", 1L, 2L, 2L);
        var duplicate = series("ws-2", "WS", "W", 1L, 2L, 1L);
        for (var input : List.of(List.of(ongoing), List.of(invalidWinner), List.of(uncertain),
                List.of(confirmed, duplicate))) {
            assertNull(MlbPostseasonBracketBuilder.build(SEASON, input).championName());
        }
    }

    private MlbPostseasonSeries series(String id, String league, String type, Long first, Long second, Long winner) {
        // 勝数の確認済みデータと指定の勝者IDを持つシリーズを作成します。
        return new MlbPostseasonSeries(SEASON, id, type, league, type, first, "Team " + first,
                second, "Team " + second, List.of(), 2, 0, winner, "Team " + winner, false);
    }
}
