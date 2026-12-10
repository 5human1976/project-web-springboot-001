package uechi.assets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 【ソースファイル名】
 * MlbAssetLoopbackStartupTests.java
 *
 * 【概要】
 * 実際の組み込みWebサーバー起動でloopback条件が有効化に反映されることを確認します。
 * 一時ディレクトリのMLBロゴPNGを127.0.0.1経由で取得し、配信設定を検証します。
 *
 * 【作成日】2026-12-11
 * 【最終更新日】2026-12-11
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
