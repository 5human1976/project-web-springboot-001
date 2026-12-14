package uechi.assets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import tools.jackson.databind.json.JsonMapper;

/**
 * 【ソースファイル名】
 * MlbAssetCatalogServiceTests.java
 *
 * 【概要】
 * 外部画像管理JSONの読み取り、検証、代表判定、リクエスト内再利用を確認します。
 * 実ユーザーデータを使わず、一時ディレクトリに作成したJSONだけを検証します。
 *
 * 【作成日】2026-12-10
 * 【最終更新日】2026-12-15
 *
 * @author masa
 * @version 1.0
 */
class MlbAssetCatalogServiceTests {

    @TempDir
    Path temporaryDirectory;

    private MlbAssetsProperties properties;
    private MlbAssetCatalogService service;

    @BeforeEach
    void setUp() throws Exception {
        // 各テスト専用の外部ルートを作り、画像配信無効の設定でサービスを構成します。
        Files.createDirectories(temporaryDirectory.resolve("images"));
        Files.createDirectories(temporaryDirectory.resolve("asset-information/mlb"));
        Files.createDirectories(temporaryDirectory.resolve("asset-information/leagues"));
        Files.createDirectories(temporaryDirectory.resolve("asset-information/teams"));
        properties = new MlbAssetsProperties();
        properties.setPath(temporaryDirectory.toString());
        properties.afterPropertiesSet();
        service = new MlbAssetCatalogService(properties, new JsonMapper());
    }

    @AfterEach
    void clearRequestContext() {
        // テスト間でリクエスト属性が共有されないようThreadLocal状態を消去します。
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void readsMlbLeagueAndTeamCatalogs() throws Exception {
        // MLB、リーグ、球団の固定パスから正常なJSONを読み取ります。
        write("mlb/logos.json", json("MLB", "mlb", "CONFIRMED", true));
        write("leagues/103.json", json("LEAGUE", "103", "CONFIRMED", true));
        write("teams/119.json", json("TEAM", "119", "CONFIRMED", true));
        assertTrue(service.readCatalog(AssetType.MLB, "mlb").isSuccess());
        assertTrue(service.readCatalog(AssetType.LEAGUE, "103").isSuccess());
        CatalogReadResult team = service.readCatalog(AssetType.TEAM, "119");
        assertTrue(team.isSuccess());
        assertEquals("119", team.catalog().entityId());
        assertFalse(properties.isEnabled());
    }

    @Test
    void ignoresUnknownFieldsAndRejectsMalformedDocuments() throws Exception {
        // 未知項目は無視し、構文不正とサイズ超過は安全に拒否します。
        write("teams/119.json", json("TEAM", "119", "UNCONFIRMED", false).replace("\"schemaVersion\"", "\"futureField\": 1, \"schemaVersion\""));
        assertTrue(service.readCatalog(AssetType.TEAM, "119").isSuccess());
        write("teams/119.json", "{bad json");
        assertFalse(service.readCatalog(AssetType.TEAM, "119").isSuccess());
        write("teams/119.json", json("TEAM", "119", "UNCONFIRMED", false) + " {} ");
        assertFalse(service.readCatalog(AssetType.TEAM, "119").isSuccess());
    }

    @Test
    void limitsUtf8CatalogByByteCount() throws Exception {
        // マルチバイト文字を含む正常なJSONを空白で256KiBちょうどに調整します。
        String json = json("TEAM", "119", "CONFIRMED", true).replace("Sample", "球団ロゴ");
        String limit = json + " ".repeat(262_144 - json.getBytes(StandardCharsets.UTF_8).length);
        write("teams/119.json", limit);
        assertEquals("球団ロゴ", service.readCatalog(AssetType.TEAM, "119").catalog().assets().get(0).displayName());

        // 同じJSONに空白を1バイト追加して容量超過を確認します。
        write("teams/119.json", limit + " ");
        assertEquals("SIZE_LIMIT", service.readCatalog(AssetType.TEAM, "119").failureCode());
    }

    @Test
    void rejectsSchemaTypesRequiredFieldsDuplicatesAndEntityMismatches() throws Exception {
        // スキーマ版、厳密なJSON型、重複キー、必須項目、要求対象との不一致を拒否します。
        String valid = json("TEAM", "119", "UNCONFIRMED", false);
        assertInvalid(valid.replace("\"schemaVersion\":1", "\"schemaVersion\":2"));
        assertInvalid(valid.replace("\"representative\":false", "\"representative\":\"false\""));
        assertInvalid(valid.replace("\"entityId\":119", "\"entityId\":\"119\""));
        assertInvalid(valid.replace("\"description\":null,", ""));
        assertInvalid(valid.replace("\"schemaVersion\":1,", "\"schemaVersion\":1,\"schemaVersion\":1,"));
        assertInvalid(valid.replace("\"entityId\":119", "\"entityId\":120"));
    }

    @Test
    void rejectsInvalidAssetIdsDuplicatesDatesLengthsAndRoles() throws Exception {
        // 画像識別子、日付、長さ、roleの違反をカタログ全体の無効として扱います。
        String valid = json("TEAM", "119", "UNCONFIRMED", false);
        assertInvalid(valid.replace("\"assetId\":\"primary\"", "\"assetId\":\"Bad ID\""));
        String entry = valid.substring(valid.indexOf("{\"assetId\""), valid.lastIndexOf("]"));
        String twoSame = valid.replace("\"assets\":[", "\"assets\":[" + entry + ",");
        assertInvalid(twoSame);
        assertInvalid(valid.replace("\"role\":\"LOGO\"", "\"role\":\"PLAYER_PHOTO\""));
        assertInvalid(valid.replace("\"checkedOn\":null", "\"checkedOn\":\"2025-02-30\""));
        assertInvalid(valid.replace("\"displayOrder\":1", "\"displayOrder\":-1"));
    }

    @Test
    void representativeMustBeUniqueAndConfirmed() throws Exception {
        // 代表指定なし、複数指定、未確認情報では代表候補を返しません。
        write("teams/119.json", json("TEAM", "119", "CONFIRMED", false));
        assertTrue(service.findRepresentative(AssetType.TEAM, "119", AssetRole.LOGO).isEmpty());
        String two = json("TEAM", "119", "CONFIRMED", true).replace("\"assets\":[", "\"assets\":[{\"assetId\":\"second\",\"role\":\"LOGO\",\"displayName\":\"Second\",\"description\":null,\"representative\":true,\"displayOrder\":2,\"season\":null,\"category\":null,\"usage\":{" + usage("CONFIRMED") + "}},");
        write("teams/119.json", two);
        assertTrue(service.findRepresentative(AssetType.TEAM, "119", AssetRole.LOGO).isEmpty());
        write("teams/119.json", json("TEAM", "119", "UNCONFIRMED", true));
        assertTrue(service.readCatalog(AssetType.TEAM, "119").isSuccess());
        assertTrue(service.findRepresentative(AssetType.TEAM, "119", AssetRole.LOGO).isEmpty());
        write("teams/119.json", json("TEAM", "119", "CONFIRMED", true));
        assertEquals("primary", service.findRepresentative(AssetType.TEAM, "119", AssetRole.LOGO).orElseThrow().assetId());
    }

    @Test
    void confirmedUsageRequiresConfirmationDatesAndMissingFilesAreSafe() throws Exception {
        // 利用確認済みの出典名と利用条件がnullの場合は登録を拒否することを確認します。
        String valid = json("TEAM", "119", "CONFIRMED", true);
        assertInvalid(valid.replace("\"Test source\"", "null"));
        assertInvalid(valid.replace("\"Personal use\"", "null"));

        // 取得日と確認日を一方ずつ欠損またはnullにして拒否を確認します。
        for (String field : new String[] {"acquiredOn", "checkedOn"}) {
            String date = "\"" + field + "\":\"2025-01-01\"";
            assertInvalid(valid.replace(date + ",", ""));
            assertInvalid(valid.replace(date, "\"" + field + "\":null"));
        }

        // 管理JSONが存在しない球団では未登録を示す結果を確認します。
        assertEquals("NOT_FOUND", service.readCatalog(AssetType.TEAM, "1").failureCode());
    }

    @Test
    void cachesResultsOnlyWithinOneRequest() throws Exception {
        // 同一リクエストでは成功・不存在結果を再利用し、別リクエストでは再読込します。
        write("teams/119.json", json("TEAM", "119", "UNCONFIRMED", false));
        ServletRequestAttributes first = bindRequest();
        assertTrue(service.readCatalog(AssetType.TEAM, "119").isSuccess());
        write("teams/119.json", json("TEAM", "119", "UNCONFIRMED", false).replace("primary", "changed"));
        assertEquals("primary", service.readCatalog(AssetType.TEAM, "119").catalog().assets().get(0).assetId());
        first.requestCompleted();

        bindRequest();
        assertEquals("changed", service.readCatalog(AssetType.TEAM, "119").catalog().assets().get(0).assetId());
        RequestContextHolder.resetRequestAttributes();
        ServletRequestAttributes missingRequest = bindRequest();
        assertFalse(service.readCatalog(AssetType.TEAM, "2").isSuccess());
        write("teams/2.json", json("TEAM", "2", "UNCONFIRMED", false));
        assertFalse(service.readCatalog(AssetType.TEAM, "2").isSuccess());
        missingRequest.requestCompleted();
        bindRequest();
        assertTrue(service.readCatalog(AssetType.TEAM, "2").isSuccess());
    }

    @Test
    void rejectsInvalidIdentifiersAndKeepsImageFeatureDisabled() throws Exception {
        // 不正識別子はファイル名に利用せず、JSON読取後も画像機能を無効に保ちます。
        assertFalse(service.readCatalog(AssetType.TEAM, "../119").isSuccess());
        assertFalse(properties.isEnabled());
        assertNotNull(properties.getRoot());
    }

    private void assertInvalid(String content) throws Exception {
        // 球団カタログを差し替えて、指定した不正JSONが拒否されることを確認します。
        write("teams/119.json", content);
        assertFalse(service.readCatalog(AssetType.TEAM, "119").isSuccess(), content);
    }

    private void write(String relative, String content) throws Exception {
        // 一時管理ディレクトリ内にテスト用JSONをUTF-8で配置します。
        Path file = temporaryDirectory.resolve("asset-information").resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    private String json(String entityType, String entityId, String status, boolean representative) {
        // 承認済みカタログ構造に従う単一レコードのJSONを組み立てます。
        String id = "MLB".equals(entityType) ? "\"mlb\"" : entityId;
        return "{\"schemaVersion\":1,\"entityType\":\"" + entityType + "\",\"entityId\":" + id
                + ",\"assets\":[{\"assetId\":\"primary\",\"role\":\"LOGO\",\"displayName\":\"Sample\","
                + "\"description\":null,\"representative\":" + representative
                + ",\"displayOrder\":1,\"season\":null,\"category\":null,\"usage\":{" + usage(status)
                + "}}]}";
    }

    private String usage(String status) {
        // UNCONFIRMEDとCONFIRMEDで必要な確認日を切り替えた利用情報JSONを返します。
        String dates = "CONFIRMED".equals(status) ? "\"2025-01-01\"" : "null";
        return "\"status\":\"" + status + "\",\"sourceName\":\"Test source\",\"sourceUrl\":null,"
                + "\"acquiredOn\":" + dates + ",\"terms\":\"Personal use\",\"checkedOn\":" + dates
                + ",\"internalNote\":null";
    }

    private ServletRequestAttributes bindRequest() {
        // 独立したMock HTTPリクエストを現在のスレッドへ設定します。
        ServletRequestAttributes attributes = new ServletRequestAttributes(new MockHttpServletRequest());
        RequestContextHolder.setRequestAttributes(attributes);
        return attributes;
    }
}
