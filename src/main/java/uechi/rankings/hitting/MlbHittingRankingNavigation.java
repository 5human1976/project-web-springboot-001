package uechi.rankings.hitting;

import java.nio.charset.StandardCharsets;
import java.time.Year;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.StringJoiner;

import org.springframework.web.util.UriUtils;

/**
 * 【ソースファイル名】
 * MlbHittingRankingNavigation.java
 *
 * 【概要】
 * 打撃ランキングの検索条件を選手詳細用に分離し、検証した条件から内部の復帰先を生成します。
 *
 * 【作成日】2026-12-17
 * 【最終更新日】2026-12-17
 *
 * @author masa
 * @version 1.0
 */
public final class MlbHittingRankingNavigation {
    private MlbHittingRankingNavigation() {}

    static String detailQuery(MlbHittingSearchCondition q, int page) {
        // 省略された初期値も明示し、ページ補正後の状態を全選手のリンクで共有します。
        var params = q.parameters(page);
        params.putIfAbsent("qualification", "all");
        params.put("sort", q.sort() == MlbHittingMetric.HR ? "hr" : q.sort().key);
        params.put("direction", q.ascending() ? "asc" : "desc");
        params.put("size", Integer.toString(q.size()));
        params.put("page", Integer.toString(page));
        var query = new StringJoiner("&");
        query.add("from=hitting");
        params.forEach((name, value) -> query.add("hit" + Character.toUpperCase(name.charAt(0))
                + name.substring(1) + "=" + UriUtils.encode(value, StandardCharsets.UTF_8)));
        return query.toString();
    }

    /**
     * 選手詳細に渡された復帰条件を検証し、ランキングの相対URLを返します。
     * @param params 選手詳細の要求パラメータ
     * @param cache 年度別の球団情報を照合するキャッシュ。利用できない場合はnull
     * @return 検証済みのランキングURL。不正時はランキング初期画面
     */
    public static String returnUrl(Map<String, String[]> params, MlbHittingRankingCache cache) {
        // 外部URLや別画面の検索条件は引き継がず、単一の遷移元と年度を必須にします。
        String initial = MlbHittingSearchCondition.URL;
        var from = params.get("from");
        if (from == null || from.length != 1 || !"hitting".equals(from[0]) || !params.containsKey("hitSeason")) {
            return initial;
        }
        var conditions = new LinkedHashMap<String, String[]>();
        for (var entry : params.entrySet()) {
            String name = entry.getKey();
            if (name.equals("from")) {
                continue;
            }
            if (!name.matches("hit[A-Z][a-zA-Z]*") || entry.getValue().length != 1) {
                return initial;
            }
            // ランキングの本塁打キーに変換し、通常の検索と同じ許可リストを適用します。
            String key = Character.toLowerCase(name.charAt(3)) + name.substring(4);
            String value = entry.getValue()[0];
            conditions.put(key, new String[] {key.equals("sort") && "hr".equals(value) ? "homeRuns" : value});
        }
        try {
            int current = Year.now(ZoneId.of("Asia/Tokyo")).getValue();
            var q = MlbHittingSearchCondition.parse(conditions, current, false);
            // 球団IDとリーグ・地区の矛盾を検出し、未取得の年度はランキング表示時に照合します。
            if (q.teamId() != null && cache != null) {
                var result = cache.peek(new MlbHittingSeasonData.Key(q.season(), q.gameType()));
                if (result != null) {
                    q.validateTeams(result.data());
                }
            }
            return MlbHittingSearchCondition.url(q.values());
        } catch (IllegalArgumentException ex) {
            // 不正な条件を破棄してもランキングへの導線を残します。
            return initial;
        }
    }
}
