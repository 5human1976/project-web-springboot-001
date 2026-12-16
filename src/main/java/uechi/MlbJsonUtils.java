package uechi;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.Period;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;

/**
 * 【ソースファイル名】
 * MlbJsonUtils.java
 *
 * 【概要】
 * MLB APIのJSONから表示用文字列・成績・プロフィールを変換する共通クラスです。
 * 欠損値や不正な型を各Serviceで同じ方法で扱います。
 *
 * 【作成日】2026-11-29
 * 【最終更新日】2026-12-15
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

    /**
     * 指定日を基準に満年齢を計算し、未設定・不正形式・未来日はnullを返します。
     * @param birthDate 生年月日
     * @param today 基準日
     * @return 満年齢またはnull
     */
    public static Integer calculateAge(String birthDate, LocalDate today) {
        // yyyy-MM-dd形式でない値は、日付解析を行わず未設定として扱います。
        if (birthDate == null || !birthDate.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) {
            return null;
        }
        try {
            // 実在する生年月日を読み取り、指定日までの満年齢を計算します。
            LocalDate birthday = LocalDate.parse(birthDate);
            return birthday.isAfter(today) ? null : Period.between(birthday, today).getYears();
        } catch (DateTimeException e) {
            // 存在しない日付の場合は、プロフィール全体をエラーにせずnullを返します。
            return null;
        }
    }

    /**
     * フィート・インチ形式の身長をcmに換算し、四捨五入した整数を返します。
     * 未設定や不正形式、整数の範囲を超える場合はnullを返します。
     * @param height 身長文字列
     * @return 身長（cm）またはnull
     */
    public static Integer convertHeightToCm(String height) {
        // 未設定の値を除外し、フィートとインチを表す整数を取り出します。
        if (height == null) {
            return null;
        }
        Matcher matcher = Pattern.compile("^\\s*(\\d+)'\\s*(\\d+)\"\\s*$").matcher(height);
        if (!matcher.matches()) {
            return null;
        }

        try {
            // インチが0〜11であることと、身長が正の値であることを確認します。
            int feet = Integer.parseInt(matcher.group(1));
            int inches = Integer.parseInt(matcher.group(2));
            if (inches > 11 || (feet == 0 && inches == 0)) {
                return null;
            }

            // 総インチをcmへ変換して四捨五入し、Integerに収まる場合だけ返します。
            long heightCm = Math.round((feet * 12.0 + inches) * 2.54);
            return heightCm <= Integer.MAX_VALUE ? (int) heightCm : null;
        } catch (NumberFormatException e) {
            // 数字が大きすぎて読み取れない場合は、変換不可としてnullを返します。
            return null;
        }
    }

    /**
     * lb単位の体重をkgに換算し、四捨五入した整数を返します。
     * 未設定の場合はnullを返します。
     * @param weightLb 体重（lb）
     * @return 体重（kg）またはnull
     */
    public static Integer convertWeightToKg(Integer weightLb) {
        // 未設定の値は保持し、設定された体重をkgに変換して四捨五入します。
        return weightLb == null ? null : (int) Math.round(weightLb * 0.45359237);
    }
}
