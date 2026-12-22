package uechi.comparisons.pitching;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static uechi.rankings.pitching.MlbPitchingSeasonData.GameType.*;
import java.time.*;
import java.util.*;
import java.util.stream.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import tools.jackson.databind.json.JsonMapper;
import uechi.rankings.pitching.*;
import uechi.rankings.pitching.MlbPitchingRankingCache.Result;
import uechi.rankings.pitching.MlbPitchingRankingCache.State;
import uechi.rankings.pitching.MlbPitchingSeasonData.GameType;
import uechi.comparisons.pitching.MlbPitchingComparisonResult.*;
import uechi.comparisons.pitching.MlbPitchingComparisonService.Deadline;
import uechi.comparisons.pitching.MlbPitchingHistoryCache.*;
import uechi.comparisons.pitching.MlbPitchingRadarService.*;
import uechi.comparisons.pitching.MlbPitchingComparisonMetric.ValueState;

/**
 * 【ソースファイル名】
 * MlbPitchingComparisonTests.java
 *
 * 【概要】
 * 投手比較の条件、役割別の評価、年度値と履歴の整合性を検証します。
 *
 * 【作成日】2026-12-22
 * 【最終更新日】2026-12-22
 *
 * @author masa
 * @version 1.0
 */
class MlbPitchingComparisonTests {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final MlbPitchingRadarService radar = new MlbPitchingRadarService();
    private final MlbPitchingRankingService rankings = mock(MlbPitchingRankingService.class);
    private final MlbPitchingHistoryService history = mock(MlbPitchingHistoryService.class);
    private final MlbPitchingComparisonService service = new MlbPitchingComparisonService(rankings, history, radar);

    private static MlbPitchingStats stats(Integer outs, int gs, int value) {
        // 全7軸の優劣が一方向に変わるように、奪三振だけを逆に設定します。
        return MlbPitchingStats.parse(JSON.readTree("""
                {"gamesPlayed":30,"gamesStarted":%d,"outs":%s,"earnedRuns":%d,"strikeOuts":%d,
                "baseOnBalls":%d,"hits":%d,"homeRuns":%d,"wins":0}
                """.formatted(gs, outs, value, 100 - value, value, value, value)));
    }

    private static MlbPitchingRankingItem item(long id, MlbPitchingStats stats) {
        // 二刀流の選手を候補として用意します。
        return new MlbPitchingRankingItem(id, "Player", null, 30, "TWP", "L", "R", "Japan", List.of(), true, stats);
    }

    private static MlbPitchingSeasonData season(int year, GameType type, List<MlbPitchingStats> stats) {
        // 1人1行の年度合算データを構築します。
        var items = IntStream.range(0, stats.size()).mapToObj(i -> item(i + 1, stats.get(i))).toList();
        return new MlbPitchingSeasonData(new MlbPitchingSeasonData.Key(year, type), Instant.EPOCH,
                2026, items, Map.of(), List.of(), true, Set.of());
    }

    private static Result fresh(MlbPitchingSeasonData data) {
        // 規定投球回を取得しない応答を再現します。
        return new Result(State.FRESH, data, null, null);
    }

    private Evaluation evaluate(MlbPitchingStats s, MlbPitchingSeasonData data) {
        // 評価対象と基準集団を独立に指定します。
        return radar.evaluate(item(99, s), data, Quality.annual(fresh(data)));
    }

    @Test
    void roleAndOverflow() {
        // 半数ちょうどと不正な登板数、整数の最大値を検証します。
        assertEquals(MlbPitchingRole.RELIEVER, MlbPitchingRole.of(30, 14));
        assertEquals(MlbPitchingRole.STARTER, MlbPitchingRole.of(30, 15));
        assertEquals(MlbPitchingRole.STARTER, MlbPitchingRole.of(Integer.MAX_VALUE, Integer.MAX_VALUE));
        for (var pair : new Integer[][]{{0,0},{-1,0},{30,null},{null,2},{10,11},{10,-1}}) {
            assertEquals(MlbPitchingRole.UNKNOWN, MlbPitchingRole.of(pair[0], pair[1]));
        }
        assertNull(MlbPitchingStats.parse(JSON.readTree("{\"gamesPlayed\":2147483648}")).gamesPlayed());
    }

    @ParameterizedTest
    @CsvSource({"2025,R,15,300","2025,R,14,90","2020,R,15,120","2020,R,14,36","2020,P,15,15","2025,P,14,6"})
    void minimum(int year, GameType type, int gs, int min) {
        // 境界直前だけを基準から除外し、本人には参考理由を保持します。
        var pool = season(year, type, List.of(stats(min - 1, gs, 1), stats(min, gs, 1), stats(min + 1, gs, 1)));
        for (int delta = -1; delta <= 1; delta++) {
            var result = evaluate(stats(min + delta, gs, 1), pool);
            assertEquals(2, result.axes().getFirst().population());
            assertEquals(delta < 0, result.pitcherReasons().contains(Reason.BELOW_MIN));
            assertEquals(type == P, result.pitcherReasons().contains(Reason.POSTSEASON));
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {9, 10, 29, 30})
    void population(int n) {
        // 全員同値と有効人数による評価区分を検証します。
        var s = stats(300, 20, 2);
        var data = season(2025, R, Collections.nCopies(n, s));
        for (var axis : evaluate(s, data).axes()) {
            assertEquals(n < 10, axis.score() == null);
            assertEquals(n >= 10 && n < 30, axis.axisReasons().contains(Reason.SMALL_POOL));
            if (n >= 10) {
                assertEquals(50, axis.score().intValueExact());
            }
        }
    }

    @ParameterizedTest
    @EnumSource(MlbPitchingRadarMetric.class)
    void directionAndPrecision(MlbPitchingRadarMetric metric) {
        // 分母が大きく表示が同じ率でも、優劣と中央百分位を正しく判定します。
        var best = stats(100000, 20, 1);
        var middle = stats(100000, 20, 2);
        var worst = stats(100000, 20, 3);
        assertTrue(metric.compareQuality(best, middle) > 0);
        assertTrue(metric.compareQuality(worst, middle) < 0);
        var pool = new ArrayList<>(Collections.nCopies(12, worst));
        pool.addAll(Collections.nCopies(4, middle));
        pool.addAll(Collections.nCopies(4, best));
        var axis = evaluate(middle, season(2025, R, pool)).axes().get(metric.ordinal());
        assertEquals(70, axis.score().intValueExact());
    }

    @Test
    void unknownOutsAndZeroWalks() {
        // OUT不明ならK/BBだけを参考値にし、四球ゼロは有効人数から除外します。
        var pool = new ArrayList<>(Collections.nCopies(30, stats(300, 20, 2)));
        pool.add(stats(null, 20, 1));
        pool.add(stats(300, 20, 0));
        var data = season(2025, P, pool);
        var e = evaluate(stats(null, 20, 2), data);
        assertEquals(Set.of(Reason.OUT_UNKNOWN, Reason.POSTSEASON), e.pitcherReasons());
        assertEquals(1, e.axes().stream().filter(a -> a.score() != null).count());
        assertEquals(30, e.axes().getLast().population());
        assertEquals(31, e.axes().getFirst().population());
        assertEquals(Block.NO_VALUE, evaluate(stats(300, 20, 0), data).axes().getLast().block());
        assertEquals(0, evaluate(stats(300, 20, 100), data).axes().getLast().score().intValueExact());
        assertEquals(Block.UNKNOWN_ROLE, evaluate(stats(300, 31, 1), data).axes().getFirst().block());
    }

    @Test
    void cellsAndRounding() {
        // 描画値、表示、欠損と算出不能を区別します。
        var hr = MlbPitchingComparisonMetric.HR_9.cell(stats(520, 20, 13));
        assertEquals(0.675, hr.value());
        assertEquals("0.68", hr.text());
        var ip = MlbPitchingComparisonMetric.IP.cell(stats(232, 20, 1));
        assertEquals(232, ip.outs());
        assertEquals(232 / 3.0, ip.value());
        assertEquals("77.1", ip.text());
        assertEquals(ValueState.UNDEFINED, MlbPitchingComparisonMetric.ERA.cell(stats(0, 20, 1)).state());
        var conflict = MlbPitchingStats.parse(JSON.readTree("{\"outs\":4,\"inningsPitched\":\"2.0\",\"wins\":0}"));
        assertEquals(ValueState.MISSING, MlbPitchingComparisonMetric.IP.cell(conflict).state());
        assertEquals(0.0, MlbPitchingComparisonMetric.W.cell(conflict).value());
    }

    @Test
    void conditions() {
        // 未選択と不正な比較指定を分離します。
        assertNull(MlbPitchingComparisonCondition.parse(Map.of(), 2026).selected());
        var c = new MlbPitchingComparisonCondition(2024, 2025, P, 1, 1);
        assertEquals(c, c.swapped().swapped());
        assertThrows(IllegalArgumentException.class, () -> new MlbPitchingComparisonCondition(2025, 2025, P, 1, 1));
        for (var q : List.of(Map.of("gameType", new String[]{"R","R"}), Map.of("other",new String[]{"1"}),
                Map.of("seasonA",new String[]{"2027"}), Map.of("playerB",new String[]{"9223372036854775808"}))) {
            assertThrows(IllegalArgumentException.class, () -> MlbPitchingComparisonCondition.parse(q, 2026));
        }
    }

    @Test
    void coverageAndOldData() {
        // 旧コンストラクタでは無警告でも完全性を推定しないことを確認します。
        var s = stats(300, 20, 2);
        var d = season(2025, R, Collections.nCopies(30, s));
        var legacy = new MlbPitchingSeasonData(d.key(), d.fetchedAt(), 2026, d.items(), Map.of(), List.of());
        assertFalse(legacy.populationVerified());
        assertEquals(Block.UNVERIFIED, evaluate(s, legacy).axes().getFirst().block());
        var old = Quality.annual(new Result(State.STALE, d, null, "失敗"));
        assertEquals(Set.of(DataReason.UPDATE_FAILED, DataReason.OLD_CACHE), old.reasons());
        assertEquals(Instant.EPOCH, old.fetchedAt());
        assertEquals(Block.NONE, radar.evaluate(item(99,s), d, old).axes().getFirst().block());
        assertEquals(Coverage.EMPTY, Quality.annual(fresh(season(2025, R, List.of()))).coverage());
    }

    @Test
    void partialCoverageAndProfileAreIndependent() {
        // 同じ警告文でも全件照合結果だけで評価可否を判定します。
        var s = stats(300, 20, 2);
        var data = season(2025, R, Collections.nCopies(30, s));
        for (boolean verified : List.of(false, true)) {
            var partial = new MlbPitchingSeasonData(data.key(), data.fetchedAt(), 2026, data.items(),
                    Map.of(), List.of("一部取得"), verified, Set.of(MlbPitchingSeasonData.FetchIssue.PROFILE));
            var quality = Quality.annual(new Result(State.PARTIAL, partial, null, null));
            assertTrue(quality.reasons().contains(DataReason.PROFILE));
            assertEquals(verified ? Coverage.COMPLETE : Coverage.INCOMPLETE, quality.coverage());
            assertEquals(verified ? Block.NONE : Block.UNVERIFIED,
                    radar.evaluate(item(1, s), partial, quality).axes().getFirst().block());
        }
    }

    @Test
    void differentYearsAndDifferentPitchers() {
        // 年度取得を枠ごとに分け、同じ試合区分の2人分の履歴を用意します。
        var p = stats(300, 20, 1);
        var q = stats(150, 0, 2);
        when(rankings.loadForComparison(eq(2024), eq(P), anyLong())).thenReturn(fresh(season(2024, P, List.of(p))));
        when(rankings.loadForComparison(eq(2025), eq(P), anyLong())).thenReturn(fresh(season(2025, P, List.of(p, q))));
        when(history.load(anyLong(), eq(P), any())).thenReturn(HistoryResult.of(null, true));
        var result = service.compare(new MlbPitchingComparisonCondition(2024, 2025, P, 1, 2));
        assertEquals(MlbPitchingRole.STARTER, result.a().role());
        assertEquals(MlbPitchingRole.RELIEVER, result.b().role());
        assertEquals(2, result.charts().lines().size());
        verify(history).load(eq(1L), eq(P), any());
        verify(history).load(eq(2L), eq(P), any());
    }

    @Test
    void twoYearsOneImmutableHistoryAndSharedDeadline() {
        // 選択した2年度だけを差し替え、元のキャッシュと中間の未登板年を検証します。
        var cached = new History(Map.of(2023, stats(6, 1, 1), 2025, stats(9, 1, 1)), Set.of(), Instant.EPOCH, List.of());
        var before = new TreeMap<>(cached.seasons());
        when(rankings.loadForComparison(eq(2023), eq(R), anyLong())).thenReturn(fresh(season(2023,R,List.of(stats(270,20,1)))));
        when(rankings.loadForComparison(eq(2025), eq(R), anyLong())).thenReturn(fresh(season(2025,R,List.of(stats(521,20,2)))));
        when(history.load(eq(1L),eq(R),any())).thenReturn(HistoryResult.of(cached, false));
        long start = System.nanoTime();
        var result = service.compare(new MlbPitchingComparisonCondition(2023,2025,R,1,1));
        var deadline = org.mockito.ArgumentCaptor.forClass(Deadline.class);
        verify(history).load(eq(1L),eq(R),deadline.capture());
        long end = deadline.getValue().endNanos();
        assertTrue(end >= start + Duration.ofSeconds(120).toNanos() && end <= System.nanoTime() + Duration.ofSeconds(120).toNanos());
        verify(rankings).loadForComparison(2023,R,end);
        verify(rankings).loadForComparison(2025,R,end);
        assertEquals(1,result.charts().lines().size());
        var ip = result.charts().lines().getFirst().metrics().get(MlbPitchingComparisonMetric.IP);
        assertEquals(270,ip.getFirst().outs());
        assertEquals(ValueState.NO_APPEARANCE,ip.get(1).state());
        assertNull(ip.get(1).value());
        assertEquals(521,ip.getLast().outs());
        assertEquals("173.2",result.rows().get(6).b());
        assertEquals("173.2",result.charts().bars().get(4).b().text());
        assertEquals(before,cached.seasons());
        assertThrows(UnsupportedOperationException.class,cached.seasons()::clear);
        // 取得できなかった年度は履歴に存在しても表示しないことを確認します。
        when(rankings.loadForComparison(eq(2025), eq(R), anyLong())).thenReturn(new Result(State.UNAVAILABLE,null,null,"失敗"));
        var retry = service.compare(result.condition());
        assertEquals(ValueState.FAILED,retry.charts().lines().getFirst().metrics().get(MlbPitchingComparisonMetric.IP).getLast().state());
        assertEquals(before,cached.seasons());
    }

    @ParameterizedTest
    @ValueSource(ints = {2,3,7})
    void commonAxes(int count) {
        // 一部の整数だけを持つ行で共通軸の下限を検証します。
        var target = count == 7 ? stats(300, 20, 2) : MlbPitchingStats.parse(JSON.readTree("""
                {"gamesPlayed":30,"gamesStarted":20,"outs":300,"earnedRuns":3,"strikeOuts":8,"homeRuns":%s}
                """.formatted(count == 3 ? "2" : "null")));
        var pool = new ArrayList<>(Collections.nCopies(31, stats(300, 20, 2)));
        pool.set(0, target);
        when(rankings.loadForComparison(eq(2025),eq(R),anyLong())).thenReturn(fresh(season(2025,R,pool)));
        when(history.load(anyLong(),eq(R),any())).thenReturn(HistoryResult.of(null,true));
        var result = service.compare(new MlbPitchingComparisonCondition(2025,2025,R,1,2));
        verify(rankings).loadForComparison(eq(2025),eq(R),anyLong());
        verify(history,times(2)).load(anyLong(),eq(R),any());
        var charts = result.charts();
        assertEquals(count,charts.axes().size());
        assertEquals(count < 3 ? 0 : 2,charts.radar().size());
        assertEquals(2,charts.lines().size());
        assertEquals(12,charts.lines().getFirst().metrics().size());
        assertEquals(8,charts.bars().size());
        assertEquals(28,result.rows().size());
        assertDoesNotThrow(() -> JSON.writeValueAsString(charts));
    }
}
