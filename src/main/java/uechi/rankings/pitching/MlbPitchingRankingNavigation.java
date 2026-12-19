package uechi.rankings.pitching;

import java.nio.charset.StandardCharsets;
import java.time.Year;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.StringJoiner;

import org.springframework.web.util.UriUtils;

/**
 * 【ソースファイル名】
 * MlbPitchingRankingNavigation.java
 *
 * 【概要】
 * 投手ランキングの検索条件を選手詳細用に分離し、検証した条件から内部の復帰先を生成します。
 *
 * 【作成日】2026-12-19
 * 【最終更新日】2026-12-19
 *
 * @author masa
 * @version 1.0
 */
public final class MlbPitchingRankingNavigation {
    private MlbPitchingRankingNavigation() {}

    static String detailQuery(MlbPitchingSearchCondition q, int page) {
        // 省略された初期値も明示し、ページ補正後の状態を全選手のリンクで共有します。
        var params = q.parameters(page);
        params.putIfAbsent("qualification", "qualified");
        params.put("sort", q.sort().key);
        params.put("direction", q.ascending() ? "asc" : "desc");
        params.put("size", Integer.toString(q.size()));
        params.put("page", Integer.toString(page));
        var query = new StringJoiner("&");
        query.add("from=pitching");
        params.forEach((name, value) -> query.add("pitch" + Character.toUpperCase(name.charAt(0))
                + name.substring(1) + "=" + UriUtils.encode(value, StandardCharsets.UTF_8)));
        return query.toString();
    }

    /**
     * 選手詳細に渡された復帰条件を検証し、ランキングの相対URLを返します。
     * @param params 選手詳細の要求パラメータ
     * @param cache 年度別の球団情報を照合するキャッシュ。利用できない場合はnull
     * @return 検証済みのランキングURL。不正時はランキング初期画面
     */
    public static String returnUrl(Map<String, String[]> params, MlbPitchingRankingCache cache) {
        // 外部URLや別画面の検索条件は引き継がず、単一の遷移元と年度を必須にします。
        String initial = MlbPitchingSearchCondition.URL;
        var from = params.get("from");
        if (from == null || from.length != 1 || !"pitching".equals(from[0]) || !params.containsKey("pitchSeason")) {
            return initial;
        }
        var conditions = new LinkedHashMap<String, String[]>();
        for (var entry : params.entrySet()) {
            String name = entry.getKey();
            if (name.equals("from")) {
                continue;
            }
            if (!name.matches("pitch[A-Z][a-zA-Z]*") || entry.getValue().length != 1) {
                return initial;
            }
            // 接頭辞を除いた検索キーを通常の検索と同じ入力検証に渡します。
            String key = Character.toLowerCase(name.charAt(5)) + name.substring(6);
            conditions.put(key, entry.getValue());
        }
        try {
            int current = Year.now(ZoneId.of("Asia/Tokyo")).getValue();
            var q = MlbPitchingSearchCondition.parse(conditions, current, false);
            // 球団IDとリーグ・地区の矛盾を検出し、未取得の年度はランキング表示時に照合します。
            if (q.teamId() != null && cache != null) {
                var result = cache.peek(new MlbPitchingSeasonData.Key(q.season(), q.gameType()));
                if (result != null) {
                    q.validateTeams(result.data());
                }
            }
            return MlbPitchingSearchCondition.url(q.values());
        } catch (IllegalArgumentException ex) {
            // 不正な条件を破棄してもランキングへの導線を残します。
            return initial;
        }
    }
}
