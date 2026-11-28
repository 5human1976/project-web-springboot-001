package uechi;

import tools.jackson.databind.JsonNode;

/**
 * 【ソースファイル名】
 * MlbJsonUtils.java
 *
 * 【概要】
 * MLB APIのJSONから表示用文字列と整数の成績を取得する共通クラスです。
 * 欠損値や不正な型を各Serviceで同じ方法で扱います。
 *
 * 【作成日】2026-11-29
 * 【最終更新日】2026-11-29
 *
 * @author masa
 * @version 1.0
 */
public final class MlbJsonUtils {
    private MlbJsonUtils() {
        // staticメソッドだけで利用するため、外部からのインスタンス生成を禁止します。
    }

    /**
     * JSON文字列の前後の空白を除去し、表示できない値はハイフンで返します。
     *
     * @param node 取得対象のJSONノード
     * @return 空白を除去した文字列。空文字や文字列以外の場合はハイフン
     * @throws NullPointerException nodeがJavaのnull参照の場合
     */
    public static String getProfileText(JsonNode node) {
        // 文字列だけを取り出して前後の空白を除き、表示できない値をハイフンにします。
        String value = node.isString() ? node.asString("").strip() : "";
        return value.isEmpty() ? "-" : value;
    }

    /**
     * 指定したJSON項目からIntegerの範囲内の整数を取得します。
     *
     * @param node 成績を保持するJSONノード
     * @param fieldName 取得する成績の項目名
     * @return 整数の成績。未設定、整数以外、範囲外の場合はnull
     * @throws NullPointerException nodeがJavaのnull参照の場合
     */
    public static Integer getBattingStat(JsonNode node, String fieldName) {
        // 整数型とIntegerの範囲を確認し、欠損や不正値を0に変換せずnullとして扱います。
        JsonNode value = node.path(fieldName);
        return value.isIntegralNumber() && value.canConvertToInt() ? value.asInt() : null;
    }
}
