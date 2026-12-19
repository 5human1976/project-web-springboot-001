package uechi.rankings.pitching;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.web.util.UriUtils;

import uechi.rankings.pitching.MlbPitchingSeasonData.GameType;

/**
 * 【ソースファイル名】
 * MlbPitchingSearchCondition.java
 *
 * 【概要】
 * 投手ランキングの検索・並べ替え条件を検証し、画面内の遷移先を組み立てます。
 *
 * 【作成日】2026-12-19
 * 【最終更新日】2026-12-19
 *
 * @author masa
 * @version 1.0
 */
record MlbPitchingSearchCondition(int season, GameType gameType, Map<String, String> values,
        Long teamId, Integer minAge, Integer maxAge, Integer minOuts, Integer minGames,
        MlbPitchingMetric sort, boolean ascending, int size, long page) {
    static final String URL = "/mlb/rankings/pitching";
    static final List<String> POSITIONS = List.of("P", "C", "1B", "2B", "3B", "SS", "LF", "CF", "RF", "OF", "DH", "TWP");
    private static final Set<String> KEYS = Set.of("season", "gameType", "name", "league", "division", "teamId",
            "position", "role", "minAge", "maxAge", "batSide", "throwSide", "country", "qualification", "minIP", "minGames",
            "sort", "direction", "size", "page");
    private static final Set<String> OPTIONAL = Set.of("name", "league", "division", "teamId", "position",
            "minAge", "maxAge", "batSide", "throwSide", "country", "minIP", "minGames");

    static MlbPitchingSearchCondition parse(Map<String, String[]> params, int current, boolean post) {
        // フォームの任意欄だけ空文字を許容し、更新トークンはURLから除外します。
        var v = new LinkedHashMap<String, String>();
        params.forEach((key, entries) -> {
            check(entries.length == 1);
            if (post && "refreshToken".equals(key)) {
                return;
            }
            String value = entries[0];
            check(KEYS.contains(key) && value != null && value.codePoints().noneMatch(Character::isISOControl));
            if (key.equals("name")) {
                value = value.strip();
                check(value.codePointCount(0, value.length()) <= 100);
            }
            if (!value.isEmpty()) {
                v.put(key, value);
            } else {
                check(OPTIONAL.contains(key));
            }
        });

        // 更新対象と検索条件の組み合わせを通信前に確認します。
        check(!post || v.containsKey("season") && v.containsKey("gameType"));
        v.putIfAbsent("season", String.valueOf(current));
        v.putIfAbsent("gameType", "R");
        check(v.get("season").matches("[0-9]{4}"));
        int year = Integer.parseInt(v.get("season"));
        check(year >= 2000 && year <= current);
        GameType type = GameType.valueOf(v.get("gameType"));
        check(POSITIONS.contains(v.getOrDefault("position", "P")));
        check(Set.of("R", "L", "S").contains(v.getOrDefault("batSide", "R")));
        check(Set.of("R", "L", "S").contains(v.getOrDefault("throwSide", "R")));
        check(Set.of("all", "started", "relieved", "starterOnly", "relieverOnly", "both")
                .contains(v.getOrDefault("role", "all")));
        check(Set.of("AL", "NL").contains(v.getOrDefault("league", "AL")));
        if (v.containsKey("division")) {
            String division = v.get("division");
            check(division.matches("20[0-5]"));
            check(!v.containsKey("league") || v.get("league").equals(Integer.parseInt(division) < 203 ? "AL" : "NL"));
        }
        if (v.containsKey("country")) {
            String country = v.get("country");
            check(country.matches("(code|raw):.{1,100}"));
            check(country.equals(countryKey(country.substring(country.indexOf(':') + 1))));
        }
        Integer min = bound(v.get("minAge"), 100);
        Integer max = bound(v.get("maxAge"), 100);
        check(min == null || max == null || min <= max);
        String mode = v.getOrDefault("qualification", "qualified");
        check(Set.of("all", "qualified", "custom").contains(mode));
        check(mode.equals("custom") == v.containsKey("minIP"));

        // 整数回をIP表記にそろえ、APIと同じ換算規則で小数部とアウト数の上限を検証します。
        Integer minOuts = null;
        if (mode.equals("custom")) {
            String ip = v.get("minIP");
            minOuts = MlbPitchingStats.parseOuts(ip.contains(".") ? ip : ip + ".0");
            check(minOuts != null);
        }

        // 指標のAPIキー以外は受け付けず、ページは補正前のlong値で保持します。
        String direction = v.getOrDefault("direction", "asc");
        check(Set.of("asc", "desc").contains(direction));
        String size = v.getOrDefault("size", "50");
        check(Set.of("25", "50", "100").contains(size));
        return new MlbPitchingSearchCondition(year, type, Collections.unmodifiableMap(v),
                v.containsKey("teamId") ? positive(v.get("teamId")) : null, min, max,
                minOuts, bound(v.get("minGames"), Integer.MAX_VALUE),
                MlbPitchingMetric.fromKey(v.getOrDefault("sort", "era")), direction.equals("asc"),
                Integer.parseInt(size), positive(v.getOrDefault("page", "1")));
    }

    private static void check(boolean valid) {
        // 外部から受け取った文字列を例外メッセージに含めず拒否します。
        if (!valid) {
            throw new IllegalArgumentException();
        }
    }

    private static long positive(String value) {
        // 符号や小数、longの範囲を超えるIDとページを拒否します。
        check(value.matches("[1-9][0-9]{0,18}"));
        return Long.parseLong(value);
    }

    private static Integer bound(String value, int limit) {
        // 未入力と数値のゼロを区別します。
        if (value == null) {
            return null;
        }
        check(value.matches("[0-9]{1,10}"));
        int n = Integer.parseInt(value);
        check(n <= limit);
        return n;
    }

    boolean qualified() {
        // APIでの規定判定が必要な場合だけ取得を要求します。
        return "qualified".equals(values.getOrDefault("qualification", "qualified"));
    }

    boolean matchesClub(MlbPitchingTeamMembership club) {
        // 移籍前後の別々の球団で条件が成立しないよう一つの所属に対して判定します。
        String league = values.get("league");
        return (teamId == null || teamId == club.teamId())
                && (league == null || Integer.valueOf(league.equals("AL") ? 103 : 104).equals(club.leagueId()))
                && (!values.containsKey("division") || values.get("division").equals(String.valueOf(club.divisionId())));
    }

    void validateTeams(MlbPitchingSeasonData data) {
        // 年度マスターが利用可能になった時点で所属先の矛盾を検出します。
        if (teamId != null && data != null) {
            var club = data.teams().get(teamId);
            check(club != null && matchesClub(club));
        }
    }

    static String countryKey(String raw) {
        // 出生国の別名を統合し、翻訳対象と原文表示を区別します。
        if (raw == null) {
            return null;
        }
        String country = switch (raw) {
            case "VEN" -> "Venezuela";
            case "DOM" -> "Dominican Republic";
            case "MEX" -> "Mexico";
            case "South Korea" -> "Republic of Korea";
            default -> raw;
        };
        return (COUNTRIES.containsKey(country) ? "code:" : "raw:") + country;
    }

    private static final Map<String, String> COUNTRIES = Map.ofEntries(
            Map.entry("USA", "アメリカ"), Map.entry("Japan", "日本"), Map.entry("Venezuela", "ベネズエラ"),
            Map.entry("Dominican Republic", "ドミニカ共和国"), Map.entry("Mexico", "メキシコ"),
            Map.entry("Republic of Korea", "韓国"), Map.entry("Taiwan", "台湾"), Map.entry("Cuba", "キューバ"),
            Map.entry("Puerto Rico", "プエルトリコ"), Map.entry("Canada", "カナダ"));

    static String countryLabel(String key) {
        // 選択肢の送信値とは別に表示名を取得します。
        String raw = key.substring(key.indexOf(':') + 1);
        return COUNTRIES.getOrDefault(raw, raw);
    }

    Map<String, String> parameters(int correctedPage) {
        // ページ数が減った場合は更新フォームにも補正後のページを渡します。
        var params = new LinkedHashMap<>(values);
        if (correctedPage != 1 || params.containsKey("page")) {
            params.put("page", Integer.toString(correctedPage));
        }
        return params;
    }

    String sortUrl(MlbPitchingMetric metric) {
        // 同じ列は方向を反転し、新しい列は指標ごとの初期方向で先頭ページに戻します。
        var params = new LinkedHashMap<>(values);
        params.put("sort", metric.key);
        boolean nextAscending = metric == sort ? !ascending : switch (metric) {
            case ERA, WHIP, BB_9, H_9 -> true;
            default -> false;
        };
        params.put("direction", nextAscending ? "asc" : "desc");
        params.remove("page");
        return url(params);
    }

    static String url(Map<String, String> params) {
        // 日本語や区切り文字を値ごとにUTF-8でエンコードします。
        var query = new java.util.StringJoiner("&", URL + "?", "");
        params.forEach((k, v) -> query.add(k + "=" + UriUtils.encode(v, StandardCharsets.UTF_8)));
        return query.toString();
    }
}
