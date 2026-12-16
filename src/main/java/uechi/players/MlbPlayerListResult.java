package uechi.players;

import static uechi.players.MlbPlayerSearchCondition.POSITIONS;
import static uechi.players.MlbPlayerSearchCondition.SIDES;

import java.math.BigInteger;
import java.text.Collator;
import java.text.Normalizer;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * 【ソースファイル名】
 * MlbPlayerListResult.java
 *
 * 【概要】
 * 年度データを変更せずに条件を照合し、指定された順序の1ページと表示範囲を返します。
 *
 * 【作成日】2026-12-16
 * 【最終更新日】2026-12-16
 *
 * @author masa
 * @version 1.0
 */
record MlbPlayerListResult(List<MlbPlayerListItem> players, int count, int page, int pages, int from, int to) {
    static MlbPlayerListResult search(MlbPlayerSeasonData data, MlbPlayerSearchCondition q) {
        // 年度全体から条件に合う選手を抽出し、元の選手と所属の順序を保持します。
        String name = normalize(q.values().get("name"));
        var matches = data.players().stream().filter(p -> matches(p, q, name))
                .sorted(order(q, data.options().countries())).toList();

        // 範囲外のページを補正してから開始位置を計算し、表示分だけをコピーします。
        int count = matches.size();
        int pages = (int) ((count + (long) q.size() - 1) / q.size());
        int page = (int) Math.min(q.page(), Math.max(1, pages));
        int start = (page - 1) * q.size();
        int end = (int) Math.min(count, (long) start + q.size());
        return new MlbPlayerListResult(List.copyOf(matches.subList(start, end)), count, page, pages,
                count == 0 ? 0 : start + 1, end);
    }

    private static boolean matches(MlbPlayerListItem p, MlbPlayerSearchCondition q, String name) {
        // プロフィールと主位置は選手単位で照合します。
        var v = q.values();
        if (q.playerId() != null && p.playerId() != q.playerId()
                || name != null && !contains(p.fullName(), name) && !contains(p.japaneseName(), name)
                || !q.age().includes(p.age()) || !q.height().includes(p.heightCm()) || !q.weight().includes(p.weightKg())
                || !equal(v.get("batSide"), p.batSide()) || !equal(v.get("pitchHand"), p.pitchHand())
                || !equal(v.get("country"), countryKey(p.birthCountry()))) {
            return false;
        }
        String position = v.get("position");
        boolean primary = "primary".equals(v.get("positionMode"));
        // 実出場のTWPは主ポジションがTWPの選手に絞り、投手・野手の出場実績は球団ごとに確認します。
        if (!primary && "TWP".equals(position) && !"TWP".equals(p.primaryPosition())) {
            return false;
        }
        if (primary && position != null && (p.primaryPosition() == null || !position(position, Set.of(p.primaryPosition()), true))) {
            return false;
        }

        // 所属条件がない場合は所属不明の選手も残し、指定時は同じ球団内ですべてを照合します。
        if (q.teamId() == null && !v.containsKey("league") && !v.containsKey("division")
                && !v.containsKey("number") && (primary || position == null)) {
            return true;
        }
        return p.memberships().stream().anyMatch(m -> (q.teamId() == null || m.teamId() == q.teamId())
                && clubMatches(v, m.leagueId(), m.divisionId())
                && (!v.containsKey("number") || m.jerseyNumbers().contains(v.get("number")))
                && (primary || position == null || position(position, m.playedPositions(), false)));
    }

    static boolean clubMatches(Map<String, String> v, Integer league, Integer division) {
        // 年度ごとのリーグと地区を使用し、所属変更のある球団にも対応します。
        return (!v.containsKey("league") || Integer.valueOf("AL".equals(v.get("league")) ? 103 : 104).equals(league))
                && equal(v.get("division"), String.valueOf(division));
    }

    private static boolean equal(String expected, String actual) {
        // 条件の省略時は欠損を含む全件を許可します。
        return expected == null || expected.equals(actual);
    }

    private static boolean position(String wanted, Set<String> positions, boolean primary) {
        // 実出場の投手・野手兼任は同じ球団の実績に限定し、公式の主TWPと区別します。
        return switch (wanted) {
            case "IF" -> positions.stream().anyMatch(Set.of("IF", "1B", "2B", "3B", "SS")::contains);
            case "OF" -> positions.stream().anyMatch(Set.of("OF", "LF", "CF", "RF")::contains);
            case "fielder" -> positions.contains("C") || position("IF", positions, primary) || position("OF", positions, primary);
            case "TWP" -> primary ? positions.contains("TWP") : positions.contains("P")
                    && (positions.contains("DH") || position("fielder", positions, false));
            default -> positions.contains(wanted);
        };
    }

    static String countryKey(String raw) {
        // 既存の別名統合と翻訳表を使い、原文のままの国を別の接頭辞で区別します。
        if (raw == null) {
            return null;
        }
        String key = MlbPlayerListService.canonicalCountry(raw);
        return (key.equals(MlbPlayerListService.countryLabel(key)) ? "raw:" : "code:") + key;
    }

    private static String normalize(String text) {
        // 表示名を変更せず、検索と比較に用いる文字列だけを正規化します。
        return text == null ? null : Normalizer.normalize(text, Normalizer.Form.NFKC).strip().toLowerCase(Locale.ROOT);
    }

    private static boolean contains(String text, String query) {
        // 欠損した名前を一致対象から除外します。
        return text != null && normalize(text).contains(query);
    }

    private static Comparator<MlbPlayerListItem> order(MlbPlayerSearchCondition q, Map<String, String> countries) {
        // 複数所属の代表値は昇降順にかかわらず最小値を使用します。
        Comparator<String> positions = Comparator.comparingInt((String s) -> POSITIONS.contains(s)
                ? POSITIONS.indexOf(s) : POSITIONS.size()).thenComparing(Comparator.naturalOrder());
        Comparator<String> sides = Comparator.comparingInt(SIDES::indexOf);
        Comparator<MlbPlayerListItem> by = switch (q.sort()) {
            case "name" -> key(q, p -> normalize(p.fullName()), String::compareTo);
            case "team" -> key(q, p -> p.memberships().stream().map(MlbPlayerTeamMembership::teamName)
                    .filter(java.util.Objects::nonNull).map(MlbPlayerListResult::normalize).min(String::compareTo).orElse(null),
                    String::compareTo);
            case "number" -> key(q, p -> p.memberships().stream().flatMap(m -> m.jerseyNumbers().stream())
                    .filter(n -> n.matches("[0-9]+")).map(BigInteger::new).min(BigInteger::compareTo).orElse(null),
                    BigInteger::compareTo);
            case "primaryPosition" -> key(q, MlbPlayerListItem::primaryPosition, positions);
            case "playedPosition" -> key(q, p -> p.playedPositions().stream().min(positions).orElse(null), positions);
            case "age" -> key(q, MlbPlayerListItem::age, Integer::compareTo);
            case "height" -> key(q, MlbPlayerListItem::heightCm, Integer::compareTo);
            case "weight" -> key(q, MlbPlayerListItem::weightKg, Integer::compareTo);
            case "batSide" -> key(q, MlbPlayerListItem::batSide, sides);
            case "pitchHand" -> key(q, MlbPlayerListItem::pitchHand, sides);
            case "country" -> {
                var collator = Collator.getInstance(Locale.JAPANESE);
                yield key(q, p -> p.birthCountry() == null ? null
                        : countries.getOrDefault(MlbPlayerListService.canonicalCountry(p.birthCountry()), p.birthCountry()),
                        (String a, String b) -> collator.compare(a, b));
            }
            case "id" -> key(q, MlbPlayerListItem::playerId, Long::compareTo);
            default -> throw new IllegalArgumentException();
        };
        return by.thenComparingLong(MlbPlayerListItem::playerId);
    }

    private static <T> Comparator<MlbPlayerListItem> key(MlbPlayerSearchCondition q,
            Function<MlbPlayerListItem, T> field, Comparator<T> comparator) {
        // 降順でも欠損値を末尾に固定します。
        return Comparator.comparing(field, Comparator.nullsLast(q.descending() ? comparator.reversed() : comparator));
    }
}
