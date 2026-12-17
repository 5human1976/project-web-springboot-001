package uechi.rankings.hitting;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 【ソースファイル名】
 * MlbHittingRankingResult.java
 *
 * 【概要】
 * 年度合算成績を絞り込み、選択指標で全体に競技順位を付けて指定ページを返します。
 *
 * 【作成日】2026-12-17
 * 【最終更新日】2026-12-17
 *
 * @author masa
 * @version 1.0
 */
record MlbHittingRankingResult(List<Row> rows, int matched, int page, int pages, int first, int last) {
    record Row(Integer rank, MlbHittingRankingItem player) {
        /** 表示するページの各指標を見出し順に整形します。
         * @return 表示用の成績一覧
         */
        public List<String> cells() {
            // 数値比較と表示で同じ指標定義を使用します。
            return Arrays.stream(MlbHittingMetric.values()).map(metric -> metric.format(player.stats())).toList();
        }
    }

    static MlbHittingRankingResult build(MlbHittingSeasonData data, MlbHittingSearchCondition q, Set<Long> qualified) {
        // 規定判定が未取得のまま全件や正常ゼロ件と誤表示することを防止します。
        if (q.qualified() && qualified == null) {
            throw new IllegalStateException("規定打席情報が未取得です。");
        }
        String name = normalize(q.values().get("name"));
        var metric = q.sort();
        Comparator<MlbHittingRankingItem> order = (left, right) -> {
            // 昇順でも欠損を末尾に置き、有効値だけ比較方向を反転します。
            var a = left.stats();
            var b = right.stats();
            boolean validA = metric.available(a);
            boolean validB = metric.available(b);
            if (!validA || !validB) {
                return Boolean.compare(validB, validA);
            }
            return q.ascending() ? metric.compareValid(a, b) : metric.compareValid(b, a);
        };
        var ordered = data.items().stream().filter(p -> matches(p, q, name, qualified))
                .sorted(order.thenComparingLong(MlbHittingRankingItem::playerId)).toList();

        // IDは並びの安定化だけに使い、ページ境界の前後も同じ順位にします。
        List<Row> ranked = new ArrayList<>();
        Integer rank = null;
        for (int i = 0; i < ordered.size(); i++) {
            var player = ordered.get(i);
            if (!metric.available(player.stats())) {
                rank = null;
            } else if (i == 0 || order.compare(ordered.get(i - 1), player) != 0) {
                rank = i + 1;
            }
            ranked.add(new Row(rank, player));
        }

        // 大きなページ指定は乗算の前に有効範囲内に補正します。
        int count = ranked.size();
        int pages = count == 0 ? 0 : (count - 1) / q.size() + 1;
        int page = (int) Math.min(q.page(), Math.max(1, pages));
        int start = (page - 1) * q.size();
        int end = start + Math.min(q.size(), count - start);
        return new MlbHittingRankingResult(List.copyOf(ranked.subList(start, end)), count, page, pages,
                count == 0 ? 0 : start + 1, end);
    }

    private static boolean matches(MlbHittingRankingItem p, MlbHittingSearchCondition q, String name, Set<Long> ids) {
        // 条件が指定された項目だけ欠損を除外し、年度合算値をそのまま比較します。
        var v = q.values();
        if (!name.isEmpty() && !normalize(p.fullName()).contains(name) && !normalize(p.japaneseName()).contains(name)) {
            return false;
        }
        if (v.containsKey("league") || v.containsKey("division") || q.teamId() != null) {
            if (p.teams().stream().noneMatch(q::matchesClub)) {
                return false;
            }
        }
        return (!v.containsKey("position") || v.get("position").equals(p.position()))
                && (!v.containsKey("batSide") || v.get("batSide").equals(p.batSide()))
                && (!v.containsKey("country") || v.get("country").equals(MlbHittingSearchCondition.countryKey(p.country())))
                && atLeast(p.age(), q.minAge())
                && (q.maxAge() == null || p.age() != null && p.age() <= q.maxAge())
                && (!q.qualified() || ids.contains(p.playerId()))
                && atLeast(p.stats().plateAppearances(), q.minPA())
                && atLeast(p.stats().gamesPlayed(), q.minGames());
    }

    private static boolean atLeast(Integer value, Integer min) {
        // 未指定時は欠損も一覧に残します。
        return min == null || value != null && value >= min;
    }

    private static String normalize(String name) {
        // 氏名の全半角・大文字小文字・姓名間の空白を吸収します。
        return name == null ? "" : Normalizer.normalize(name, Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT).replaceAll("(?U)\\s+", "");
    }
}
