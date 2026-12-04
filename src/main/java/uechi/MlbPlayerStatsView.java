package uechi;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * 【ソースファイル名】
 * MlbPlayerStatsView.java
 *
 * 【概要】
 * 選手の年度別成績から表と棒グラフに共通の表示データを作ります。
 * 比較に使う年度を選び、各項目の最大値・最小値を判定します。
 *
 * 【作成日】2026-12-05
 * 【最終更新日】2026-12-05
 *
 * @author masa
 * @version 1.0
 */
public final class MlbPlayerStatsView {
    private static final List<Column> HITTING = List.of(
            new Column("試合"), new Column("打数"), new Column("安打"), new Column("本塁打"),
            new Column("打点"), new Column("四球"), new Column("三振", true), new Column("盗塁"),
            new Column("打率"), new Column("OPS"));
    private static final List<Column> PITCHING = List.of(
            new Column("登板"), new Column("先発"), new Column("勝利"), new Column("敗戦", true),
            new Column("セーブ"), new Column("防御率", true), new Column("投球回"),
            new Column("被安打", true), new Column("自責点", true), new Column("与四球", true),
            new Column("奪三振"), new Column("WHIP", true));

    /** 数値列の表示名と比較方向を表します。 */
    public record Column(String label, boolean minimum) {
        private Column(String label) {
            this(label, false);
        }
    }

    /** 表示文字列と比較・作図用の値を持つ成績セルを表します。 */
    public record Cell(String text, BigDecimal chartValue, boolean highlighted) {}

    /** 表示する年度と球団、成績セルを表します。 */
    public record Row(String year, Long teamId, String teamName, boolean seasonTotal, List<Cell> cells) {}

    /** 成績表とグラフを表示するカードのデータを表します。 */
    public record Stats(List<Column> columns, List<Row> rows, List<String> excludedYears, int initialColumn) {}

    /** 表示前の年度と成績、率を評価できる条件を保持します。 */
    private record Source(String year, Long teamId, String teamName, boolean seasonTotal, boolean mlb,
            List<Object> values, boolean validRate) {}

    private MlbPlayerStatsView() {}

    /**
     * 年度別打撃成績の表示データを作ります。
     *
     * @param seasons 取得済みの年度別打撃成績
     * @return 表とグラフに共通の表示データ
     */
    public static Stats hitting(List<MlbPlayerHittingSeason> seasons) {
        // 列順をそろえ、打数を確認できる年度だけ率を評価します。
        var sources = seasons.stream().map(season -> new Source(season.getSeason(), season.getTeamId(),
                season.getTeamName(), season.isSeasonTotal(), season.isMlb(),
                Arrays.asList(season.getGamesPlayed(), season.getAtBats(), season.getHits(), season.getHomeRuns(),
                        season.getRbi(), season.getBaseOnBalls(), season.getStrikeOuts(), season.getStolenBases(),
                        season.getAvg(), season.getOps()),
                season.getAtBats() != null && season.getAtBats() > 0)).toList();
        return build(sources, HITTING, 3);
    }

    /**
     * 年度別投手成績の表示データを作ります。
     *
     * @param seasons 取得済みの年度別投手成績
     * @return 表とグラフに共通の表示データ
     */
    public static Stats pitching(List<MlbPlayerPitchingSeason> seasons) {
        // 投球回の表記を保持し、アウトが確認できる年度だけ率を評価します。
        var sources = seasons.stream().map(season -> {
            BigDecimal outs = outs(season.getInningsPitched());
            return new Source(season.getSeason(), season.getTeamId(), season.getTeamName(),
                    season.isSeasonTotal(), season.isMlb(),
                    Arrays.asList(season.getGamesPlayed(), season.getGamesStarted(), season.getWins(),
                            season.getLosses(), season.getSaves(), season.getEra(), season.getInningsPitched(),
                            season.getHits(), season.getEarnedRuns(), season.getBaseOnBalls(), season.getStrikeOuts(),
                            season.getWhip()), outs != null && outs.signum() > 0);
        }).toList();
        return build(sources, PITCHING, 10);
    }

    private static Stats build(List<Source> sources, List<Column> columns, int initialColumn) {
        // MLBの各年度につき、単独の成績行または明示された年度合計を1行だけ選びます。
        Map<String, List<Source>> byYear = sources.stream()
                .filter(row -> row.mlb() && row.year() != null && row.year().matches("[1-9][0-9]{3}"))
                .collect(Collectors.groupingBy(Source::year));
        var selected = byYear.values().stream().map(MlbPlayerStatsView::representative)
                .filter(java.util.Objects::nonNull).collect(Collectors.toSet());
        var excludedYears = byYear.entrySet().stream().filter(entry -> representative(entry.getValue()) == null)
                .map(Map.Entry::getKey).sorted().toList();

        // 比較対象の値を一度だけ検証し、その値を作図にも使用します。
        var numbers = sources.stream().map(row -> IntStream.range(0, columns.size())
                .mapToObj(i -> selected.contains(row) ? numericValue(row, columns.get(i), i) : null)
                .toList()).toList();
        var extremes = IntStream.range(0, columns.size()).mapToObj(i -> {
            var values = numbers.stream().map(row -> row.get(i)).filter(java.util.Objects::nonNull).toList();
            if (values.size() < 2) {
                return null;
            }
            return columns.get(i).minimum() ? Collections.min(values) : Collections.max(values);
        }).toList();

        // 取得順の表を作り、元の文字列と数値の比較結果を同じセルに保持します。
        var rows = IntStream.range(0, sources.size()).mapToObj(rowIndex -> {
            Source row = sources.get(rowIndex);
            var cells = IntStream.range(0, columns.size()).mapToObj(i -> {
                Object display = row.values().get(i);
                BigDecimal value = numbers.get(rowIndex).get(i);
                BigDecimal extreme = extremes.get(i);
                return new Cell(display == null ? "-" : display.toString(), value,
                        value != null && extreme != null && value.compareTo(extreme) == 0);
            }).toList();
            String name = row.seasonTotal() ? (row.mlb() ? "年度合計" : "年度合計（比較対象外）") : row.teamName();
            return new Row(row.year(), row.seasonTotal() ? null : row.teamId(),
                    name == null || name.isBlank() ? "-" : name, row.seasonTotal(), cells);
        }).toList();
        return new Stats(columns, rows, excludedYears, initialColumn);
    }

    private static Source representative(List<Source> rows) {
        // 複数の候補がある年度は合計行が一意に特定できる場合だけ採用します。
        if (rows.size() == 1) {
            return rows.getFirst();
        }
        var totals = rows.stream().filter(Source::seasonTotal).toList();
        return totals.size() == 1 ? totals.getFirst() : null;
    }

    private static BigDecimal numericValue(Source row, Column column, int index) {
        // 欠損、不正値と、出場機会を確認できない率の項目を除外します。
        String label = column.label();
        Object raw = row.values().get(index);
        if (raw == null || (!row.validRate() && List.of("打率", "OPS", "防御率", "WHIP").contains(label))) {
            return null;
        }
        if ("投球回".equals(label)) {
            return outs(raw.toString());
        }
        String text = raw.toString();
        return text.matches("(?:[0-9]+(?:\\.[0-9]+)?|\\.[0-9]+)") && text.length() <= 32
                ? new BigDecimal(text) : null;
    }

    private static BigDecimal outs(String innings) {
        // 小数部分はアウト数として読み取り、通常の小数と同じ比較をしないようにします。
        if (innings == null || !innings.matches("[0-9]{1,9}(?:\\.[012])?")) {
            return null;
        }
        String[] parts = innings.split("\\.");
        return BigDecimal.valueOf(Long.parseLong(parts[0]) * 3 + (parts.length == 2 ? Integer.parseInt(parts[1]) : 0));
    }
}
