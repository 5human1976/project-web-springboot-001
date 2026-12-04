package uechi;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import uechi.MlbPostseasonBracket.Card;
import uechi.MlbPostseasonBracket.Connection;

/**
 * 【ソースファイル名】
 * MlbPostseasonBracketBuilder.java
 *
 * 【概要】
 * 集計済みのポストシーズンシリーズから、確定した勝ち上がりと画面上の配置を生成します。
 *
 * 【作成日】2026-12-04
 * 【最終更新日】2026-12-04
 *
 * @author masa
 * @version 1.0
 */
final class MlbPostseasonBracketBuilder {

    private static final int WORLD_SERIES = 3;
    private static final int FIRST_CARD_ROW = 3;
    private static final List<Round> ROUNDS = List.of(new Round("AL", "F", 2), new Round("AL", "D", 2),
            new Round("AL", "L", 1), new Round("WS", "W", 1), new Round("NL", "L", 1),
            new Round("NL", "D", 2), new Round("NL", "F", 2));

    private MlbPostseasonBracketBuilder() {
    }

    /**
     * 指定年度の対戦カードと、根拠を確認できる接続線を組み立てます。
     *
     * @param season 表示対象年度
     * @param series Serviceが返した表示順のシリーズ
     * @return トーナメントと優勝チームの表示情報
     */
    static MlbPostseasonBracket build(int season, List<MlbPostseasonSeries> series) {
        // 入力上の位置でレコードを区別し、リーグとラウンドのコードで配置先の列を決めます。
        List<List<Integer>> rounds = ROUNDS.stream().<List<Integer>>map(round -> new ArrayList<>()).toList();
        for (int index = 0; index < series.size(); index++) {
            MlbPostseasonSeries matchup = series.get(index);
            if (matchup.getSeason() != season) {
                continue;
            }
            for (int round = 0; round < ROUNDS.size(); round++) {
                Round definition = ROUNDS.get(round);
                if (definition.league().equals(matchup.getLeagueCode())
                        && definition.gameType().equals(matchup.getGameType())) {
                    rounds.get(round).add(index);
                    break;
                }
            }
        }

        // 中央側の接続先を先に配置し、手前のカードの上下を接続先に合わせます。
        Map<Integer, Slot> links = findLinks(rounds, series);
        Map<Integer, Card> placed = new LinkedHashMap<>();
        for (int round : new int[] {WORLD_SERIES, 2, 4, 1, 5, 0, 6}) {
            placeRound(round, rounds.get(round), series, links, placed);
        }

        // 配置済みのカード間に線を引き、残りは元のシリーズ別一覧で確認できるようにします。
        List<Connection> connections = new ArrayList<>();
        links.forEach((from, slot) -> {
            Card source = placed.get(from);
            Card target = placed.get(slot.seriesIndex());
            if (source != null && target != null) {
                connections.add(connection(source, target));
            }
        });
        List<MlbPostseasonSeries> unplaced = new ArrayList<>();
        for (int index = 0; index < series.size(); index++) {
            if (!placed.containsKey(index)) {
                unplaced.add(series.get(index));
            }
        }

        // 読み上げと画面で同じ列順・上から下の順にカードを渡します。
        List<Card> cards = placed.values().stream()
                .sorted(Comparator.comparingInt(Card::column).thenComparingInt(Card::row))
                .toList();
        return new MlbPostseasonBracket(cards, List.copyOf(connections), List.copyOf(unplaced),
                championName(rounds.get(WORLD_SERIES), series));
    }

    private static Map<Integer, Slot> findLinks(List<List<Integer>> rounds, List<MlbPostseasonSeries> series) {
        var links = new LinkedHashMap<Integer, Slot>();
        var claimed = new HashSet<Slot>();
        var contested = new HashSet<Slot>();

        // 中央のWSへ向かう隣接ラウンドを調べ、配置枠を超えたシリーズも候補の検証に含めます。
        for (int round = 0; round < rounds.size(); round++) {
            if (round == WORLD_SERIES) {
                continue;
            }
            List<Integer> next = rounds.get(round < WORLD_SERIES ? round + 1 : round - 1);
            for (int index : rounds.get(round)) {
                MlbPostseasonSeries source = series.get(index);
                Long winner = winnerId(source);
                if (winner == null) {
                    continue;
                }
                var matches = next.stream().filter(id -> hasTeam(series.get(id), winner)).toList();
                if (matches.size() != 1) {
                    continue;
                }

                // 参加枠を複数の接続元が取り合う場合は、いずれも描画しません。
                int target = matches.getFirst();
                Slot slot = new Slot(target, winner);
                if (!claimed.add(slot)) {
                    contested.add(slot);
                }
                if (hasBothTeams(source) && hasBothTeams(series.get(target))) {
                    links.put(index, slot);
                }
            }
        }
        links.values().removeAll(contested);
        return links;
    }

    private static void placeRound(int round, List<Integer> indexes, List<MlbPostseasonSeries> series,
            Map<Integer, Slot> links, Map<Integer, Card> placed) {
        // 表示枠を確保し、接続先に合わせられる対戦に先に位置を割り当てます。
        int capacity = ROUNDS.get(round).capacity();
        Integer[] rows = new Integer[capacity];
        List<Integer> remaining = new ArrayList<>(capacity);
        for (int index : indexes.subList(0, Math.min(indexes.size(), capacity))) {
            Slot link = links.get(index);
            Card target = link == null ? null : placed.get(link.seriesIndex());
            int row = target == null || capacity == 1 ? -1 : preferredRow(target, link);
            if (row >= 0 && rows[row] == null) {
                rows[row] = index;
            } else {
                remaining.add(index);
            }
        }

        // 配置先を決められなかった対戦は、空いた枠に元の順序で並べます。
        var fallback = remaining.iterator();
        for (int row = 0; row < capacity; row++) {
            Integer index = rows[row];
            if (index == null && fallback.hasNext()) {
                index = fallback.next();
            }
            if (index != null) {
                MlbPostseasonSeries matchup = series.get(index);
                placed.put(index, new Card(matchup, 2 * round + 1, FIRST_CARD_ROW + row, 3 - capacity,
                        winnerId(matchup)));
            }
        }
    }

    private static int preferredRow(Card target, Slot link) {
        // DSへは相手カードと同じ段、中央のCSへは相手カードの参加チーム順にそろえます。
        return target.rowSpan() == 1 ? target.row() - FIRST_CARD_ROW
                : (Objects.equals(target.series().getTeam1Id(), link.teamId()) ? 0 : 1);
    }

    private static Connection connection(Card source, Card target) {
        // 行の中心を結び、右側のリーグは中央に向かって線の向きを反転します。
        int x1 = source.column() < target.column() ? 0 : 100;
        int x2 = 100 - x1;
        int y1 = center(source);
        int y2 = center(target);
        String points = String.format(Locale.ROOT, "%d,%d 50,%d 50,%d %d,%d", x1, y1, y1, y2, x2, y2);
        return new Connection(source, target, Math.min(source.column(), target.column()) + 1, points);
    }

    private static int center(Card card) {
        // 2行の共通グリッド内で、各カードの中心を0～100の座標に変換します。
        return 50 * (card.row() - FIRST_CARD_ROW) + 25 * card.rowSpan();
    }

    private static String championName(List<Integer> worldSeries, List<MlbPostseasonSeries> series) {
        // 対象年度のWSが1件のときだけ、確定した勝者名を使用します。
        if (worldSeries.size() != 1) {
            return null;
        }
        MlbPostseasonSeries matchup = series.get(worldSeries.getFirst());
        String name = matchup.getWinnerTeamName();
        return winnerId(matchup) != null && name != null && !name.isBlank() && !"-".equals(name) ? name : null;
    }

    private static Long winnerId(MlbPostseasonSeries matchup) {
        // 既存の判定を参照し、重複のない参加枠に対応する確定勝者IDだけを採用します。
        Long winner = matchup.getWinnerTeamId();
        if (!matchup.isWinnerConfirmed() || matchup.isResultsUncertain() || winner == null || winner <= 0) {
            return null;
        }
        boolean first = winner.equals(matchup.getTeam1Id());
        boolean second = winner.equals(matchup.getTeam2Id());
        return first != second ? winner : null;
    }

    private static boolean hasBothTeams(MlbPostseasonSeries matchup) {
        // 欠損・無効・重複のない参加チームIDを確認します。
        Long first = matchup.getTeam1Id();
        Long second = matchup.getTeam2Id();
        return first != null && first > 0 && second != null && second > 0 && !first.equals(second);
    }

    private static boolean hasTeam(MlbPostseasonSeries matchup, Long teamId) {
        // 参加枠に勝者IDが含まれるかを確認します。
        return teamId.equals(matchup.getTeam1Id()) || teamId.equals(matchup.getTeam2Id());
    }

    /**
     * 【ソースファイル名】
     * MlbPostseasonBracketBuilder.java
     *
     * 【概要】
     * グリッドの1列に対応するリーグとラウンド、および最大カード数を示します。
     *
     * 【作成日】2026-12-04
     * 【最終更新日】2026-12-04
     *
     * @author masa
     * @version 1.0
     */
    private record Round(String league, String gameType, int capacity) {
    }

    /**
     * 【ソースファイル名】
     * MlbPostseasonBracketBuilder.java
     *
     * 【概要】
     * 次ラウンドのシリーズとチームIDで接続先の参加枠を特定します。
     *
     * 【作成日】2026-12-04
     * 【最終更新日】2026-12-04
     *
     * @author masa
     * @version 1.0
     */
    private record Slot(int seriesIndex, long teamId) {
    }
}
