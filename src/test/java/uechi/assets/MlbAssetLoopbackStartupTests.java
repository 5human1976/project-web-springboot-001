package uechi.assets;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import tools.jackson.databind.json.JsonMapper;

/**
 * 【ソースファイル名】
 * MlbAssetLoopbackStartupTests.java
 *
 * 【概要】
 * 実際の組み込みWebサーバー起動でloopback条件が有効化に反映されることを確認します。
 * 一時ディレクトリのMLBロゴPNGを127.0.0.1経由で取得し、配信設定を検証します。
 *
 * 【作成日】2026-12-11
 * 【最終更新日】2026-12-15
 *
 * @author masa
 * @version 1.0
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"server.address=127.0.0.1", "server.port=0"})
class MlbAssetLoopbackStartupTests {

    private static final Path ASSETS_ROOT = createAssetsRoot();

    @Autowired
    private MlbAssetsProperties properties;

    @Autowired
    private MlbAssetModelAssembler assembler;

    private final HttpClient client = HttpClient.newHttpClient();

    @Value("${local.server.port}")
    private int localServerPort;

    @DynamicPropertySource
    static void registerAssetsRoot(DynamicPropertyRegistry registry) {
        // 実際の組み込みサーバーへ隔離した一時ルートを設定します。
        registry.add("mlb.assets.path", () -> ASSETS_ROOT.toString());
    }

    @AfterAll
    static void removeAssetsRoot() throws Exception {
        // 実サーバー検証で使用した一時画像領域をテスト後に削除します。
        try (var paths = Files.walk(ASSETS_ROOT)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (Exception exception) {
                    throw new IllegalStateException("一時画像領域を削除できません。", exception);
                }
            });
        }
    }

    @Test
    void startsEmbeddedServerOnLoopbackAndServesValidatedPng() throws Exception {
        // 実際のServletWebServerApplicationContextと検証済みルートで有効化されたことを確認します。
        assertTrue(properties.isEnabled());
        assertEquals(ASSETS_ROOT.toRealPath(), properties.getRoot());

        // 実際に127.0.0.1で起動した組み込みサーバーからMLBロゴPNGを取得します。
        URI uri = URI.create("http://127.0.0.1:" + localServerPort
                + "/assets/images/mlb/logos/primary/primary.png");
        HttpRequest request = HttpRequest.newBuilder(uri).GET().build();
        HttpResponse<byte[]> response = HttpClient.newHttpClient().send(request,
                HttpResponse.BodyHandlers.ofByteArray());

        // 許可済みの代表PNGだけが画像として配信されることを確認します。
        assertEquals(200, response.statusCode());
        assertTrue(response.headers().firstValue("Content-Type").orElse("").startsWith("image/png"));
        assertTrue(response.body().length > 8);
    }

    @Test
    void hidesErrorDetailsForDeniedImagesOverHttp() throws Exception {
        // PNGだけを配置した未登録状態、利用未確認、確認済みでPNG破損の順に検証します。
        Path image = copyTeamImage(119);
        Path catalog = ASSETS_ROOT.resolve("asset-information/teams/119.json");
        String json = teamCatalog(119);
        assertPrivateNotFound();
        Files.writeString(catalog, json.replace("CONFIRMED", "UNCONFIRMED"));
        assertPrivateNotFound();
        Files.writeString(catalog, json);
        assertEquals(200, fetch(119, "image/png", "").statusCode());
        Files.writeString(image, "invalid PNG");
        assertPrivateNotFound();
    }

    private void assertPrivateNotFound() throws Exception {
        // 通常要求と詳細情報を求める要求の両方でHTMLとJSONの実応答を検証します。
        for (String query : new String[] {"", "?trace=true&message=true&exception=true&errors=true"}) {
            for (String accept : new String[] {"text/html", "application/json"}) {
                HttpResponse<byte[]> response = fetch(119, accept, query);
                assertEquals(404, response.statusCode());
                assertTrue(response.headers().firstValue("Cache-Control").orElse("").contains("no-store"));
                assertTrue(response.headers().firstValue("Content-Type").orElse("").startsWith(accept));
                String body = new String(response.body(), StandardCharsets.UTF_8);
                assertTrue(body.contains("404"));

                // 例外名、スタックフレーム、一時ルートの物理パスが本文に含まれないことを確認します。
                for (String detail : new String[] {"Exception", "org.springframework.", "java.base/",
                        "No static resource", ASSETS_ROOT.getFileName().toString(), "asset-information"}) {
                    assertFalse(body.contains(detail), detail);
                }
                if ("application/json".equals(accept)) {
                    var error = JsonMapper.builder().build().readTree(body);
                    assertEquals(404, error.path("status").asInt());
                    for (String field : new String[] {"trace", "exception", "message", "errors"}) {
                        assertFalse(error.has(field), field);
                    }
                }
            }
        }
    }

    @Test
    void restoresTeamLogoFromBackup(@TempDir Path backup) throws Exception {
        // 復元専用の球団データを作成し、参照と実配信を確認して両ファイルを退避します。
        Path image = copyTeamImage(120);
        Path catalog = Files.writeString(ASSETS_ROOT.resolve("asset-information/teams/120.json"), teamCatalog(120));
        assertTrue(assembler.teamLogo(120).available());
        HttpResponse<byte[]> original = fetch(120, "image/png", "");
        assertEquals(200, original.statusCode());
        Path savedImage = Files.copy(image, backup.resolve("primary.png"));
        Path savedCatalog = Files.copy(catalog, backup.resolve("120.json"));

        // 一時領域の画像と管理JSONを削除し、参照不可と別リクエストの404を確認します。
        Files.delete(image);
        Files.delete(catalog);
        assertFalse(assembler.teamLogo(120).available());
        assertEquals(404, fetch(120, "application/json", "").statusCode());

        // 両ファイルを元の位置へ戻し、復元前と同じPNGが配信されることを確認します。
        Files.copy(savedImage, image);
        Files.copy(savedCatalog, catalog);
        assertTrue(assembler.teamLogo(120).available());
        HttpResponse<byte[]> restored = fetch(120, "image/png", "");
        assertEquals(200, restored.statusCode());
        assertArrayEquals(original.body(), restored.body());
    }

    private Path copyTeamImage(int id) throws Exception {
        // テスト専用のMLBロゴを球団別の一時ディレクトリに複製します。
        Path directory = Files.createDirectories(ASSETS_ROOT.resolve("images/teams/" + id + "/logos/primary"));
        Files.createDirectories(ASSETS_ROOT.resolve("asset-information/teams"));
        return Files.copy(ASSETS_ROOT.resolve("images/mlb/logos/primary/primary.png"), directory.resolve("primary.png"));
    }

    private String teamCatalog(int id) throws Exception {
        // テスト用の管理JSONを数値型の球団IDに変換します。
        return Files.readString(ASSETS_ROOT.resolve("asset-information/mlb/logos.json"))
                .replace("\"MLB\"", "\"TEAM\"").replace("\"mlb\"", Integer.toString(id));
    }

    private HttpResponse<byte[]> fetch(int id, String accept, String query) throws Exception {
        // 組み込みサーバーへ指定した応答形式で新しいGETリクエストを送信します。
        URI uri = URI.create("http://127.0.0.1:" + localServerPort
                + "/assets/images/teams/" + id + "/logos/primary/primary.png" + query);
        return client.send(HttpRequest.newBuilder(uri).header("Accept", accept).build(),
                HttpResponse.BodyHandlers.ofByteArray());
    }

    private static Path createAssetsRoot() {
        // テスト専用の外部ルート、カタログ、最小PNGを作成します。
        try {
            Path root = Files.createTempDirectory("mlb-loopback-assets-");
            Files.createDirectories(root.resolve("images/mlb/logos/primary"));
            Files.createDirectories(root.resolve("asset-information/mlb"));
            BufferedImage image = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
            try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                ImageIO.write(image, "png", output);
                Files.write(root.resolve("images/mlb/logos/primary/primary.png"), output.toByteArray());
            } finally {
                image.flush();
            }
            String json = "{\"schemaVersion\":1,\"entityType\":\"MLB\",\"entityId\":\"mlb\","
                    + "\"assets\":[{\"assetId\":\"primary\",\"role\":\"LOGO\","
                    + "\"displayName\":\"Test MLB Logo\",\"description\":null,"
                    + "\"representative\":true,\"displayOrder\":1,\"season\":null,\"category\":null,"
                    + "\"usage\":{\"status\":\"CONFIRMED\",\"sourceName\":\"Test source\","
                    + "\"sourceUrl\":null,\"acquiredOn\":\"2025-01-01\",\"terms\":\"Test terms\","
                    + "\"checkedOn\":\"2025-01-01\",\"internalNote\":null}}]}";
            Files.writeString(root.resolve("asset-information/mlb/logos.json"), json);
            return root;
        } catch (Exception exception) {
            throw new ExceptionInInitializerError(exception);
        }
    }
}
