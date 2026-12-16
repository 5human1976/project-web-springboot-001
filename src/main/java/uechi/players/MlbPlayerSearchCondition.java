package uechi.players;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.web.util.UriUtils;

/**
 * 【ソースファイル名】
 * MlbPlayerSearchCondition.java
 *
 * 【概要】
 * 年度別の検索条件を検証し、画面遷移で引き継ぐ値を管理します。
 *
 * 【作成日】2026-12-16
 * 【最終更新日】2026-12-16
 *
 * @author masa
 * @version 1.0
 */
record MlbPlayerSearchCondition(int season, Map<String, String> values, Long teamId, Long playerId,
        Range age, Range height, Range weight, String sort, boolean descending, long page, int size) {
    static final List<String> SORTS = List.of("name", "team", "number", "primaryPosition", "playedPosition",
            "age", "batSide", "pitchHand", "height", "weight", "country", "id");
    static final List<String> POSITIONS = List.of("P", "C", "1B", "2B", "3B", "SS", "LF", "CF", "RF", "OF", "DH", "TWP");
    static final List<String> SIDES = List.of("R", "L", "S");
    private static final Set<String> KEYS = Set.of("season", "name", "league", "division", "teamId", "number",
            "positionMode", "position", "batSide", "pitchHand", "country", "minAge", "maxAge",
            "minHeight", "maxHeight", "minWeight", "maxWeight", "playerId", "sort", "direction", "page", "size");

    /** 上下限を含む範囲で、未指定のときだけ欠損値を許容します。 */
    record Range(Integer min, Integer max) {
        boolean includes(Integer value) {
            // 片側だけ指定された場合も欠損値を除外します。
            return (min == null && max == null) || value != null
                    && (min == null || min <= value) && (max == null || value <= max);
        }
    }

    static MlbPlayerSearchCondition parse(Map<String, String[]> params, int current, boolean post) {
        // 送信された値を一度だけ読み取り、未指定の任意項目をURLから除外します。
        var v = new LinkedHashMap<String, String>();
        params.forEach((key, entries) -> {
            if (post && key.equals("refreshToken")) {
                return;
            }
            check(KEYS.contains(key) && entries.length == 1);
            String raw = entries[0];
            check(raw.length() <= 512 && raw.chars().noneMatch(Character::isISOControl));
            String value = raw.strip();
            if (Set.of("season", "page", "size", "sort", "direction", "positionMode").contains(key)) {
                check(!value.isEmpty() && value.equals(raw));
            }
            if (!value.isEmpty()) {
                v.put(key, value);
            }
        });

        // 年度、名前、番号、出身国と固定の選択肢を取得開始前に確認します。
        check(!post || v.containsKey("season"));
        String year = v.getOrDefault("season", Integer.toString(current));
        check(year.matches("[0-9]{4}"));
        int season = Integer.parseInt(year);
        check(season >= 2000 && season <= current);
        v.put("season", year);
        String name = v.getOrDefault("name", "");
        check(name.codePointCount(0, name.length()) <= 100);
        check(!v.containsKey("number") || v.get("number").matches("[0-9]{1,20}"));
        if (v.containsKey("country")) {
            String country = v.get("country");
            check(country.matches("(?:code|raw):.{1,100}"));
            check(country.equals(MlbPlayerListResult.countryKey(country.substring(country.indexOf(':') + 1))));
        }
        check(SIDES.contains(v.getOrDefault("batSide", "R")) && SIDES.contains(v.getOrDefault("pitchHand", "R")));
        check(List.of("primary", "played").contains(v.getOrDefault("positionMode", "played")));
        String position = v.getOrDefault("position", "P");
        check(POSITIONS.contains(position) || List.of("IF", "fielder").contains(position));
        String league = v.get("league");
        String division = v.get("division");
        check(league == null || league.equals("AL") || league.equals("NL"));
        if (division != null) {
            check(division.matches("20[0-5]"));
            check(league == null || league.equals(Integer.parseInt(division) < 203 ? "AL" : "NL"));
        }

        // 巨大な正のページ番号もlongの範囲で保持し、検索後に補正します。
        String sort = v.getOrDefault("sort", "name");
        String direction = v.getOrDefault("direction", "asc");
        String size = v.getOrDefault("size", "50");
        check(SORTS.contains(sort) && List.of("asc", "desc").contains(direction));
        check(List.of("25", "50", "100").contains(size));
        return new MlbPlayerSearchCondition(season, Collections.unmodifiableMap(v),
                positive(v.get("teamId")), positive(v.get("playerId")), range(v, "Age", 100),
                range(v, "Height", 999), range(v, "Weight", 999), sort, direction.equals("desc"),
                positive(v.getOrDefault("page", "1")), Integer.parseInt(size));
    }

    private static Long positive(String text) {
        // 先頭ゼロを持つ背番号とは別にIDとページ番号を正整数として扱います。
        if (text == null) {
            return null;
        }
        check(text.matches("[1-9][0-9]{0,18}"));
        return Long.valueOf(text);
    }

    private static Range range(Map<String, String> values, String field, int limit) {
        // 指定された境界だけを変換して上下限の逆転を拒否します。
        Integer min = bound(values.get("min" + field), limit);
        Integer max = bound(values.get("max" + field), limit);
        check(min == null || max == null || min <= max);
        return new Range(min, max);
    }

    private static Integer bound(String text, int limit) {
        // 桁数を制限し、負数や小数を受け付けないようにします。
        if (text == null) {
            return null;
        }
        check(text.matches("[0-9]{1,3}"));
        int n = Integer.parseInt(text);
        check(n <= limit);
        return n;
    }

    private static void check(boolean valid) {
        // 入力文字列を例外に含めず、呼び出し側で400応答に変換します。
        if (!valid) {
            throw new IllegalArgumentException();
        }
    }

    Map<String, String> at(long number) {
        // 補正後のページを手動更新とページ移動の両方へ反映します。
        var params = new LinkedHashMap<>(values);
        if (number == 1) {
            params.remove("page");
        } else {
            params.put("page", Long.toString(number));
        }
        return params;
    }

    String sortUrl(String key) {
        // 同じ列だけ方向を切り替え、新しい列では昇順から開始します。
        var params = at(1);
        params.put("sort", key);
        params.put("direction", sort.equals(key) && !descending ? "desc" : "asc");
        return url(params);
    }

    static String url(Map<String, String> params) {
        // 戻り先と更新後の遷移先を選手一覧に固定します。
        return "/mlb/players?" + query(params);
    }

    static String query(Map<String, String> params) {
        // 一覧と詳細のどちらでも日本語や予約文字を値ごとに一度だけ符号化します。
        return params.entrySet().stream().map(e -> e.getKey() + "=" + UriUtils.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
    }
}
