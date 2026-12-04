package uechi;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * 【ソースファイル名】
 * MlbPlayerStatsViewTests.java
 *
 * 【概要】
 * 年度別成績の比較対象、強調表示と作図用の数値を確認します。
 *
 * 【作成日】2026-12-05
 * 【最終更新日】2026-12-05
 *
 * @author masa
 * @version 1.0
 */
class MlbPlayerStatsViewTests {
    @Test
    void comparesOnlyOneMlbRowPerSeason() {
        // 途中移籍の年度では合計を優先し、合計の欠損やMLB外の成績を比較から外します。
        var result = MlbPlayerStatsView.hitting(List.of(
                hitter("2020", 108L, true, false, 0, 0, ".000", "0.00"),
                hitter("2021", 108L, true, false, 23, 10, ".310", "1.036"),
                hitter("2021", 119L, true, false, 30, 10, ".100", ".700"),
                hitter("2021", null, true, true, 12, 20, ".310", "1.036"),
                hitter("2022", 119L, true, false, 12, 100, ".299", ".990"),
                hitter("2023", 108L, true, false, 24, 100, ".350", "2.50"),
                hitter("2023", 119L, true, false, 25, 100, ".350", "2.50"),
                hitter("2024", null, false, true, 100, 100, ".400", "3.00"),
                hitter("-", 119L, true, false, 45, 100, ".400", "3.00"),
                hitter("2025", null, true, false, null, 100, "NaN", "  ")));
        var rows = result.rows();
        assertEquals(10, rows.size());
        assertEquals(List.of("2023"), result.excludedYears());
        assertEquals("年度合計", rows.get(3).teamName());
        assertNull(rows.get(3).teamId());
        assertEquals("-", rows.getLast().teamName());
        assertFalse(rows.getLast().seasonTotal());
        assertEquals(List.of("0", "12", "12"), chartLabels(result, 3));
        assertEquals(List.of("12", "12"), highlightedLabels(result, 3));
        assertEquals(List.of(".310"), highlightedLabels(result, 8));
        assertEquals(List.of("1.036"), highlightedLabels(result, 9));
        assertNull(rows.getFirst().cells().get(8).chartValue());
        assertNull(rows.getLast().cells().get(3).chartValue());
    }

    @Test
    void preservesInningsAndRejectsInvalidRates() {
        // 投球回をアウト数で比較し、投球回が0・不明の率は比較対象から除外します。
        var result = MlbPlayerStatsView.pitching(List.of(
                pitcher("2020", "6.0", "10.25"), pitcher("2021", "6.1", "2.87"),
                pitcher("2022", "6.2", "2.87"), pitcher("2023", "7.0", "3.99"),
                pitcher("2024", "6.3", "1.20"), pitcher("2025", "0.0", "0.00")));
        assertEquals(List.of(18, 19, 20, 21, 0), result.rows().stream()
                .map(row -> row.cells().get(6).chartValue()).filter(java.util.Objects::nonNull)
                .map(BigDecimal::intValueExact).toList());
        assertEquals(List.of("6.0", "6.1", "6.2", "7.0", "0.0"), chartLabels(result, 6));
        assertEquals(List.of("7.0"), highlightedLabels(result, 6));
        assertEquals(List.of("2.87", "2.87"), highlightedLabels(result, 5));
        assertEquals(List.of("1.09", "1.09", "1.09", "1.09"), highlightedLabels(result, 11));
    }

    @Test
    void needsTwoValidValuesForHighlight() {
        // 有効な0をグラフに残し、同じ項目の有効値が1件だけなら強調しません。
        var result = MlbPlayerStatsView.hitting(List.of(
                hitter("2020", 108L, true, false, 0, 0, "-", "-"),
                hitter("2021", 119L, true, false, null, 0, "-", "-")));
        assertEquals(List.of("0"), chartLabels(result, 3));
        assertTrue(highlightedLabels(result, 3).isEmpty());
        assertTrue(chartLabels(result, 8).isEmpty());
    }

    private MlbPlayerHittingSeason hitter(String year, Long id, boolean mlb, boolean total,
            Integer homeRuns, int atBats, String avg, String ops) {
        // 比較対象の項目だけを変えた打撃の固定データを作成します。
        return new MlbPlayerHittingSeason(year, 1, atBats, 0, homeRuns, 0, 0, 0, 0, avg, ops,
                id, id == null ? "-" : "Club " + id, mlb, total);
    }

    private MlbPlayerPitchingSeason pitcher(String year, String innings, String era) {
        // 投球回と率系項目を比較できる投手の固定データを作成します。
        return new MlbPlayerPitchingSeason(year, 1, 1, 0, 0, 0, era, innings, 0, 0, 0, 1, "1.09",
                119L, "Dodgers", true, false);
    }

    private List<String> highlightedLabels(MlbPlayerStatsView.Stats stats, int index) {
        // 指定列の強調対象を抽出します。
        return stats.rows().stream().map(row -> row.cells().get(index))
                .filter(MlbPlayerStatsView.Cell::highlighted).map(MlbPlayerStatsView.Cell::text).toList();
    }

    private List<String> chartLabels(MlbPlayerStatsView.Stats stats, int index) {
        // グラフへ渡る有効な値の元表記を抽出します。
        return stats.rows().stream().map(row -> row.cells().get(index))
                .filter(cell -> cell.chartValue() != null).map(MlbPlayerStatsView.Cell::text).toList();
    }
}
