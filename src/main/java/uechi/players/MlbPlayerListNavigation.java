package uechi.players;

import java.time.Year;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 【ソースファイル名】
 * MlbPlayerListNavigation.java
 *
 * 【概要】
 * 選手一覧と選手詳細の間で、一覧の検索条件と表示位置を引き継ぎます。
 *
 * 【作成日】2026-12-16
 * 【最終更新日】2026-12-16
 *
 * @author masa
 * @version 1.0
 */
public final class MlbPlayerListNavigation {
    private MlbPlayerListNavigation() {}

    static String detailQuery(Map<String, String> conditions) {
        // 詳細画面の年度と区別し、検索用の球団IDも一覧専用の名前で引き継ぎます。
        var params = new LinkedHashMap<String, String>();
        params.put("from", "players");
        params.put("season", conditions.get("season"));
        conditions.forEach((key, value) -> params.put("list" + Character.toUpperCase(key.charAt(0)) + key.substring(1), value));
        params.putIfAbsent("listPage", "1");
        return MlbPlayerSearchCondition.query(params);
    }

    /**
     * 選手詳細に渡された一覧条件を検証し、選手一覧への相対URLを生成します。
     *
     * @param params 選手詳細の要求パラメータ
     * @return 検証済みの選手一覧URL
     * @throws IllegalArgumentException 一覧の年度や検索条件が不正な場合
     */
    public static String returnUrl(Map<String, String[]> params) {
        // 一覧専用の条件だけを元の項目名に戻し、未知の項目や重複は一覧と同じ規則で拒否します。
        var conditions = new LinkedHashMap<String, String[]>();
        params.forEach((key, values) -> {
            if (key.startsWith("list")) {
                if (key.length() <= 4 || !Character.isUpperCase(key.charAt(4))) {
                    throw new IllegalArgumentException();
                }
                conditions.put(Character.toLowerCase(key.charAt(4)) + key.substring(5), values);
            }
        });
        if (!conditions.containsKey("season")) {
            throw new IllegalArgumentException();
        }
        int current = Year.now(ZoneId.of("Asia/Tokyo")).getValue();
        var checked = MlbPlayerSearchCondition.parse(conditions, current, false);
        return MlbPlayerSearchCondition.url(checked.values());
    }
}
