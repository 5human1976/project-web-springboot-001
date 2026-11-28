package uechi;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 【ソースファイル名】
 * MlbJsonUtilsTests.java
 *
 * 【概要】
 * JSON補助処理の値・型・整数範囲とJavaのnull参照に対する動作を確認するクラスです。
 *
 * 【作成日】2026-11-29
 * 【最終更新日】2026-11-29
 *
 * @author masa
 * @version 1.0
 */
class MlbJsonUtilsTests {
    private final JsonMapper mapper = new JsonMapper();

    @Test
    void trimsTextAndPreservesNumericText() {
        // 通常の文字列と数字の文字列を実際のJSONから読み取り、前後の空白だけを除去します。
        JsonNode node = mapper.readTree("{\"name\":\"  Shohei Ohtani  \",\"zero\":\"0\",\"number\":\"123\"}");
        assertEquals("Shohei Ohtani", MlbJsonUtils.getProfileText(node.path("name")));
        assertEquals("0", MlbJsonUtils.getProfileText(node.path("zero")));
        assertEquals("123", MlbJsonUtils.getProfileText(node.path("number")));
    }

    @Test
    void replacesEmptyMissingAndNonTextValues() {
        // 空文字・空白・欠損・文字列以外の各型をハイフンとして扱うことを確認します。
        JsonNode node = mapper.readTree("""
                {"empty":"","blank":" \\t\\n　","nil":null,"zero":0,"negative":-1,
                 "decimal":1.5,"bool":true,"array":[],"object":{},
                 "max":2147483647,"min":-2147483648,
                 "above":2147483648,"below":-2147483649}
                """);
        for (String field : new String[] {"empty", "blank", "nil", "missing", "zero", "negative",
                "decimal", "bool", "array", "object", "max", "min", "above", "below"}) {
            assertEquals("-", MlbJsonUtils.getProfileText(node.path(field)), field);
        }
    }

    @Test
    void preservesIntegersIncludingZeroAndBoundaries() {
        // 正常な整数・0・負数・Integerの上下限を変換せず保持することを確認します。
        JsonNode node = mapper.readTree("""
                {"normal":123,"zero":0,"negative":-1,"max":2147483647,"min":-2147483648}
                """);
        assertEquals(Integer.valueOf(123), MlbJsonUtils.getBattingStat(node, "normal"));
        assertEquals(Integer.valueOf(0), MlbJsonUtils.getBattingStat(node, "zero"));
        assertEquals(Integer.valueOf(-1), MlbJsonUtils.getBattingStat(node, "negative"));
        assertEquals(Integer.valueOf(Integer.MAX_VALUE), MlbJsonUtils.getBattingStat(node, "max"));
        assertEquals(Integer.valueOf(Integer.MIN_VALUE), MlbJsonUtils.getBattingStat(node, "min"));
    }

    @Test
    void rejectsMissingWrongTypesAndOutOfRangeIntegers() {
        // 欠損・不正型・範囲外の整数を0へ変換せずnullとして扱うことを確認します。
        JsonNode node = mapper.readTree("""
                {"empty":"","blank":" ","text":"name","nil":null,"number":"123","zero":"0",
                 "decimal":1.5,"wholeDecimal":1.0,"bool":false,"array":[],"object":{},
                 "above":2147483648,"below":-2147483649}
                """);
        for (String field : new String[] {"empty", "blank", "text", "nil", "missing", "number", "zero",
                "decimal", "wholeDecimal", "bool", "array", "object", "above", "below"}) {
            assertNull(MlbJsonUtils.getBattingStat(node, field), field);
        }
        assertNull(MlbJsonUtils.getBattingStat(node.path("nil"), "value"));
        assertNull(MlbJsonUtils.getBattingStat(node.path("missing"), "value"));
    }

    @Test
    void preservesNullReferenceExceptionForText() {
        // Javaのnull参照では既存と同じNullPointerExceptionが発生することを確認します。
        assertThrows(NullPointerException.class, () -> MlbJsonUtils.getProfileText(null));
    }

    @Test
    void preservesNullReferenceExceptionForInteger() {
        // Javaのnull参照を欠損JSONとして扱わず、既存の例外動作を維持することを確認します。
        assertThrows(NullPointerException.class, () -> MlbJsonUtils.getBattingStat(null, "hits"));
    }
}
