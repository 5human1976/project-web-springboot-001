package uechi.assets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.abort;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.Comparator;
import java.util.zip.CRC32;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.web.WebAppConfiguration;

import tools.jackson.databind.json.JsonMapper;

/**
 * 【ソースファイル名】
 * MlbAssetDeliveryTests.java
 *
 * 【概要】
 * 一時領域のPNG画像に対するパス・内容検証、代表参照、直接URL配信とHTTP条件要求を確認します。
 * 専用テスト構成だけで配信を有効にし、本番設定の安全性ゲートは変更しません。
 *
 * 【作成日】2026-12-10
 * 【最終更新日】2026-12-15
 *
 * @author masa
 * @version 1.0
 */
@SpringJUnitConfig(classes = MlbAssetDeliveryTests.TestConfiguration.class)
@WebAppConfiguration
class MlbAssetDeliveryTests {

    private static Path assetsRoot;

    @Autowired
    private WebApplicationContext applicationContext;

    @Autowired
    private MlbAssetPathPolicy pathPolicy;

    @Autowired
    private MlbAssetsProperties properties;

    @Autowired
    private MlbAssetCatalogService catalogService;

    @Autowired
    private MlbAssetResolver assetResolver;

    @Autowired
    private MlbAssetModelAssembler assetModelAssembler;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() throws Exception {
        // 各テストの前に許可パスと有効な最小PNGを用意し、独立したMockMvcを構築します。
        Files.createDirectories(assetsRoot.resolve("images/teams/119/logos/primary"));
        Files.createDirectories(assetsRoot.resolve("images/mlb/logos/primary"));
        Files.createDirectories(assetsRoot.resolve("asset-information/teams"));
        Files.createDirectories(assetsRoot.resolve("asset-information/mlb"));
        writePng("images/teams/119/logos/primary/primary.png", 1, 1);
        writePng("images/mlb/logos/primary/primary.png", 1, 1);
        writeCatalog(teamCatalog(true, true, "primary"));
        writeMlbCatalog();
        mockMvc = MockMvcBuilders.webAppContextSetup(applicationContext).build();
    }

    @AfterAll
    static void removeTemporaryAssets() throws Exception {
        // テスト用外部ディレクトリを使用後に削除します。
        if (assetsRoot != null && Files.exists(assetsRoot)) {
            try (var paths = Files.walk(assetsRoot)) {
                paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                    try {
                        Files.deleteIfExists(path);
                    } catch (Exception exception) {
                        throw new IllegalStateException("一時画像領域を削除できません。", exception);
                    }
                });
            }
        }
    }

    @Test
    void validatesNormalPngAndReturnsRepresentativeReference() throws Exception {
        // 正常PNGを検証し、代表画像参照には公開URLと代替テキストを返します。
        assertTrue(catalogService.readCatalog(AssetType.TEAM, "119").isSuccess());
        assertTrue(properties.isEnabled());
        assertTrue(Files.exists(assetsRoot.resolve("images/teams/119/logos/primary/primary.png")));
        assertNotNull(properties.resolveImageFile("teams/119/logos/primary/primary.png"));
        assertTrue(pathPolicy.resolve(AssetType.TEAM, "119", "primary").isPresent());
        AssetReference reference = assetResolver.resolveRepresentative(AssetType.TEAM, "119", "球団ロゴ");
        assertTrue(reference.available());
        assertEquals("/assets/images/teams/119/logos/primary/primary.png", reference.url());
        assertEquals("Test Team", reference.altText());
    }

    @Test
    void resolvesDistinctTeamLogosUsingNumericEntityIds() throws Exception {
        // entityIdは引用符なしの正の整数で登録し、別球団にはprimary以外の代表画像を指定します。
        writePng("images/teams/120/logos/alternate/primary.png", 2, 1);
        Files.writeString(assetsRoot.resolve("asset-information/teams/120.json"),
                "{\"schemaVersion\":1,\"entityType\":\"TEAM\",\"entityId\":120,\"assets\":["
                        + entry("alternate", true, true) + "]}");

        // 球団IDと代表画像IDが一致するURLを確認し、未登録球団にはURLを返さないことを確認します。
        assertEquals("/assets/images/teams/119/logos/primary/primary.png", assetModelAssembler.teamLogo(119).url());
        String url = "/assets/images/teams/120/logos/alternate/primary.png";
        assertEquals(url, assetModelAssembler.teamLogo(120).url());
        mockMvc.perform(get(url)).andExpect(status().isOk()).andExpect(content().contentType("image/png"));
        assertEquals(new AssetReference(null, "", false), assetModelAssembler.teamLogo(999));
    }

    @Test
    void rejectsStringTeamEntityId() throws Exception {
        // PNGが有効でもentityIdを文字列で登録した場合は、画面用URLと直接配信を拒否します。
        writeCatalog(teamCatalog(true, true, "primary").replace(":119,", ":\"119\","));
        assertEquals(new AssetReference(null, "", false), assetModelAssembler.teamLogo(119));
        assert404NoStore("/assets/images/teams/119/logos/primary/primary.png");
    }

    @Test
    void assemblesNormalMlbLogoReferenceFromIsolatedAssetRoot() {
        // 隔離したテスト画像領域のMLBロゴPNGから利用可能な画面参照を組み立てます。
        AssetReference reference = assetModelAssembler.mlbLogo();

        // MLBロゴの固定URLを返し、外部管理領域の絶対パスを公開しないことを確認します。
        assertTrue(reference.available());
        assertEquals("/assets/images/mlb/logos/primary/primary.png", reference.url());
    }

    @Test
    void rejectsMissingTinyBadSignatureFakeExtensionAndUndecodablePng() throws Exception {
        // ファイル不存在、極小値、PNG署名不一致、拡張子偽装、破損PNGを拒否します。
        Path image = assetsRoot.resolve("images/teams/119/logos/primary/primary.png");
        Files.delete(image);
        assertUnavailable(assetResolver.resolveRepresentative(AssetType.TEAM, "119", "fallback"));
        assertFalse(pathPolicy.resolve(AssetType.TEAM, "119", "primary").isPresent());
        assert404NoStore("/assets/images/teams/119/logos/primary/primary.png");
        writeBytes("images/teams/119/logos/primary/primary.png", new byte[0]);
        assertFalse(pathPolicy.resolve(AssetType.TEAM, "119", "primary").isPresent());
        writeBytes("images/teams/119/logos/primary/primary.png", "not a png".getBytes());
        assertFalse(pathPolicy.resolve(AssetType.TEAM, "119", "primary").isPresent());
        byte[] signatureOnly = {(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a};
        writeBytes("images/teams/119/logos/primary/primary.png", signatureOnly);
        assertFalse(pathPolicy.resolve(AssetType.TEAM, "119", "primary").isPresent());
    }

    @Test
    void acceptsOnlyPngSizesUpToFiveMiB() throws Exception {
        // どちらもデコードできるPNGを使い、容量だけで判定が変わることを確認します。
        for (int size : new int[] {5_242_880, 5_242_881}) {
            byte[] png = sizedPng(size);
            assertEquals(size, png.length);
            assertNotNull(ImageIO.read(new ByteArrayInputStream(png)));
            writeBytes("images/teams/119/logos/primary/primary.png", png);
            assertEquals(size == 5_242_880, pathPolicy.resolve(AssetType.TEAM, "119", "primary").isPresent());
        }
    }

    @Test
    void acceptsDimensionAndPixelLimits() throws Exception {
        // 幅・高さ・総画素数の各上限に一致するPNGを順番に検証します。
        String path = "images/teams/119/logos/primary/primary.png";
        writePng(path, 2048, 1);
        assertTrue(pathPolicy.resolve(AssetType.TEAM, "119", "primary").isPresent());
        writePng(path, 1, 2048);
        assertTrue(pathPolicy.resolve(AssetType.TEAM, "119", "primary").isPresent());
        writePng(path, 2000, 2000);
        assertTrue(pathPolicy.resolve(AssetType.TEAM, "119", "primary").isPresent());
    }

    @Test
    void rejectsOversizedImagesAndDimensionsBeforeDecode() throws Exception {
        // 幅・高さ・総画素数を個別に超過する画像の拒否を確認します。
        writePng("images/teams/119/logos/primary/primary.png", 1, 2049);
        assertFalse(pathPolicy.resolve(AssetType.TEAM, "119", "primary").isPresent());
        writePng("images/teams/119/logos/primary/primary.png", 2049, 1);
        assertFalse(pathPolicy.resolve(AssetType.TEAM, "119", "primary").isPresent());
        writePng("images/teams/119/logos/primary/primary.png", 2000, 2001);
        assertFalse(pathPolicy.resolve(AssetType.TEAM, "119", "primary").isPresent());
    }

    @Test
    void rejectsCatalogWithoutRepresentative() throws Exception {
        // 確認済みでも代表指定のない画像を自動選択しないことを確認します。
        writeCatalog(teamCatalog(true, false, "primary"));
        assertUnavailable(assetResolver.resolveRepresentative(AssetType.TEAM, "119", "fallback"));
    }

    @Test
    void rejectsMultipleRepresentatives() throws Exception {
        // 両方のPNGを用意し、代表指定の重複だけで選択を拒否することを確認します。
        writePng("images/teams/119/logos/secondary/primary.png", 1, 1);
        writeCatalog("{\"schemaVersion\":1,\"entityType\":\"TEAM\",\"entityId\":119,\"assets\":["
                + entry("primary", true, true) + "," + entry("secondary", true, true) + "]}");
        assertUnavailable(assetResolver.resolveRepresentative(AssetType.TEAM, "119", "fallback"));
    }

    @Test
    void rejectsUnconfirmedRepresentative() throws Exception {
        // 代表指定があっても利用条件の未確認時は画像なしになることを確認します。
        writeCatalog(teamCatalog(false, true, "primary"));
        assertUnavailable(assetResolver.resolveRepresentative(AssetType.TEAM, "119", "fallback"));
    }

    @Test
    void rejectsMalformedRepresentativeCatalog() throws Exception {
        // 解析できないJSONでは代表画像のURLを返さないことを確認します。
        writeCatalog("{broken");
        assertUnavailable(assetResolver.resolveRepresentative(AssetType.TEAM, "119", "fallback"));
    }

    @Test
    void servesOnlyRegisteredConfirmedPngAndRejectsTraversalAndOutOfScopeTypes() throws Exception {
        // 確認済みの非代表登録画像は配信でき、未登録・未確認・JSON・対象外パスは拒否します。
        Files.createDirectories(assetsRoot.resolve("images/teams/119/logos/secondary"));
        writePng("images/teams/119/logos/secondary/primary.png", 1, 1);
        writeCatalog("{\"schemaVersion\":1,\"entityType\":\"TEAM\",\"entityId\":119,\"assets\":["
                + entry("primary", false, true) + "," + entry("secondary", false, true) + "]}");
        mockMvc.perform(get("/assets/images/teams/119/logos/secondary/primary.png"))
                .andExpect(status().isOk()).andExpect(content().contentType("image/png"));
        assert404NoStore("/assets/images/teams/119/logos/missing/primary.png");
        assert404NoStore("/assets/images/teams/119/logos/primary/../primary.png");
        assert404NoStore("/assets/images/teams/119/asset-information/teams/119.json");
        assert404NoStore("/assets/images/teams/119/uniform/home/primary.png");
        assert404NoStore("/assets/images/teams/119/logos/secondary/primary.jpg");
        writeCatalog(teamCatalog(false, true, "primary"));
        assert404NoStore("/assets/images/teams/119/logos/primary/primary.png");
    }

    @Test
    void supportsGetHeadLastModifiedAndRejectsConditionalRequestAfterRevocation() throws Exception {
        // GETとHEAD、Last-Modifiedによる304を確認し、利用取消後は条件付き要求を404にします。
        MvcResult initial = mockMvc.perform(get("/assets/images/teams/119/logos/primary/primary.png"))
                .andExpect(status().isOk()).andExpect(content().contentType("image/png")).andReturn();
        String lastModified = initial.getResponse().getHeader("Last-Modified");
        assertNotNull(lastModified);
        assertTrue(initial.getResponse().getHeader("Cache-Control").contains("private"));
        assertTrue(initial.getResponse().getHeader("Cache-Control").contains("no-cache"));
        mockMvc.perform(head("/assets/images/teams/119/logos/primary/primary.png"))
                .andExpect(status().isOk()).andExpect(content().contentType("image/png"));
        mockMvc.perform(get("/assets/images/teams/119/logos/primary/primary.png")
                .header("If-Modified-Since", lastModified)).andExpect(status().isNotModified());

        // 利用状態を取り消したJSONでは、Last-Modifiedが一致していても304にしません。
        writeCatalog(teamCatalog(false, true, "primary"));
        mockMvc.perform(get("/assets/images/teams/119/logos/primary/primary.png")
                .header("If-Modified-Since", lastModified)).andExpect(status().isNotFound())
                .andExpect(result -> assertTrue(result.getResponse().getHeader("Cache-Control").contains("no-store")));
    }

    @Test
    void refreshedImageIsReturnedAndNoRequestCacheHidesPhysicalPaths() throws Exception {
        // リクエスト間キャッシュなしで差し替えPNGを再取得し、外部参照に物理パスを含めません。
        String imageUrl = "/assets/images/teams/119/logos/primary/primary.png";
        MvcResult initial = mockMvc.perform(get(imageUrl)).andExpect(status().isOk()).andReturn();
        byte[] changed = pngBytes(2, 2);
        Path image = assetsRoot.resolve("images/teams/119/logos/primary/primary.png");
        writeBytes("images/teams/119/logos/primary/primary.png", changed);
        Files.setLastModifiedTime(image, FileTime.from(Instant.parse("2030-01-01T00:00:02Z")));
        MvcResult response = mockMvc.perform(get(imageUrl)
                .header("If-Modified-Since", initial.getResponse().getHeader("Last-Modified")))
                .andExpect(status().isOk()).andReturn();
        assertEquals(changed.length, response.getResponse().getContentAsByteArray().length);
        AssetReference reference = assetResolver.resolveRepresentative(AssetType.TEAM, "119", "Logo");
        assertFalse(reference.url().contains(assetsRoot.toString()));
    }

    @Test
    void supportsApplicationContextPathPrefix() throws Exception {
        // WARのコンテキストパスが画像URLの前に付いてもResourceHandlerへ到達します。
        String servletPath = "/assets/images/teams/119/logos/primary/primary.png";
        mockMvc.perform(get("/hub" + servletPath).contextPath("/hub").servletPath(servletPath))
                .andExpect(status().isOk()).andExpect(content().contentType("image/png"));
    }

    @Test
    void rejectsImageSymlinkWhenTheOperatingSystemAllowsCreatingOne() throws Exception {
        // 画像ファイル自体が許可ルート外へのリンクの場合は検証で拒否します。
        Path target = assetsRoot.resolve("outside-image.png");
        Path link = assetsRoot.resolve("images/teams/119/logos/primary/primary.png");
        Files.write(target, pngBytes(1, 1));
        Files.delete(link);
        try {
            Files.createSymbolicLink(link, target);
        } catch (Exception exception) {
            abort("画像シンボリックリンクを作成できないため未実施: " + exception.getClass().getSimpleName());
        }
        try {
            assertFalse(pathPolicy.resolve(AssetType.TEAM, "119", "primary").isPresent());
        } finally {
            Files.deleteIfExists(link);
        }
    }

    @Test
    void rejectsImageJunctionWhenTheOperatingSystemAllowsCreatingOne() throws Exception {
        // 画像ディレクトリが画像ルート外へ向くjunctionの場合は検証で拒否します。
        Path target = assetsRoot.resolve("outside-image-directory");
        Files.createDirectories(target);
        Files.write(target.resolve("primary.png"), pngBytes(1, 1));
        Path directory = assetsRoot.resolve("images/teams/119/logos/primary");
        Files.delete(directory.resolve("primary.png"));
        Files.delete(directory);
        Process process;
        try {
            process = new ProcessBuilder("cmd.exe", "/c", "mklink /J \"" + directory + "\" \"" + target + "\"")
                    .redirectErrorStream(true).start();
        } catch (Exception exception) {
            abort("画像junction検証でcmd.exeを起動できないため未実施です。");
            return;
        }
        byte[] output = process.getInputStream().readAllBytes();
        if (process.waitFor() != 0 || !Files.exists(directory, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            abort("画像junctionを作成できないため未実施です。");
        }
        try {
            assertFalse(pathPolicy.resolve(AssetType.TEAM, "119", "primary").isPresent(),
                    new String(output, java.nio.charset.StandardCharsets.UTF_8));
        } finally {
            Files.deleteIfExists(directory);
        }
    }

    private void assertUnavailable(AssetReference reference) {
        // 画像が利用できない参照情報にURLが残っていないことを確認します。
        assertFalse(reference.available());
        assertEquals(null, reference.url());
        assertEquals("fallback", reference.altText());
    }

    private void assert404NoStore(String uri) throws Exception {
        // 拒否対象URLがHTTP 404となり、応答が保存されないことを確認します。
        mockMvc.perform(get(uri)).andExpect(status().isNotFound())
                .andExpect(result -> assertTrue(result.getResponse().getHeader("Cache-Control").contains("no-store")));
    }

    @Test
    void resolvesRegisteredLeagueLogos() throws Exception {
        // 未登録のリーグには画像URLがないことを確認します。
        assertEquals(new AssetReference(null, "", false), assetModelAssembler.leagueLogo(999));

        // primary以外の代表画像を両リーグに登録し、画面用URLと直接配信を確認します。
        for (int id : new int[] {103, 104}) {
            String url = "/assets/" + writeLeagueLogo(id, true);
            assertEquals(url, assetModelAssembler.leagueLogo(id).url());
            mockMvc.perform(get(url)).andExpect(status().isOk()).andExpect(content().contentType("image/png"));
        }
    }

    @Test
    void rejectsUnconfirmedLeagueLogoAndInvalidPng() throws Exception {
        // ALの利用条件が未確認でも、確認済みのNLは利用できることを確認します。
        String al = writeLeagueLogo(103, false);
        String nl = writeLeagueLogo(104, true);
        assertFalse(assetModelAssembler.leagueLogo(103).available());
        assert404NoStore("/assets/" + al);
        assertTrue(assetModelAssembler.leagueLogo(104).available());

        // 確認済みでもPNGが破損していれば画面用URLと直接配信の両方を拒否します。
        Files.writeString(assetsRoot.resolve(nl), "invalid");
        assertFalse(assetModelAssembler.leagueLogo(104).available());
        assert404NoStore("/assets/" + nl);
    }

    private String writeLeagueLogo(int id, boolean confirmed) throws Exception {
        // テスト専用ルートに横長のPNGとリーグ別の管理JSONを作成します。
        String path = "images/leagues/" + id + "/logos/alternate/primary.png";
        writePng(path, 2, 1);
        Files.createDirectories(assetsRoot.resolve("asset-information/leagues"));
        Files.writeString(assetsRoot.resolve("asset-information/leagues/" + id + ".json"),
                "{\"schemaVersion\":1,\"entityType\":\"LEAGUE\",\"entityId\":" + id + ",\"assets\":["
                        + entry("alternate", true, confirmed) + "]}");
        return path;
    }

    private void writeCatalog(String json) throws Exception {
        // 外部管理JSONをテストルートへUTF-8で配置します。
        Files.writeString(assetsRoot.resolve("asset-information/teams/119.json"), json);
    }

    private void writeMlbCatalog() throws Exception {
        // テスト専用のMLBロゴ登録と利用確認状態をJSONで作成します。
        String json = "{\"schemaVersion\":1,\"entityType\":\"MLB\",\"entityId\":\"mlb\",\"assets\":["
                + entry("primary", true, true) + "]}";
        Files.writeString(assetsRoot.resolve("asset-information/mlb/logos.json"), json);
    }

    private String teamCatalog(boolean confirmed, boolean representative, String assetId) {
        // 球団ロゴ1件分の管理JSONを作成します。
        return "{\"schemaVersion\":1,\"entityType\":\"TEAM\",\"entityId\":119,\"assets\":["
                + entry(assetId, representative, confirmed) + "]}";
    }

    private String entry(String assetId, boolean representative, boolean confirmed) {
        // 利用確認状態と代表指定を持つテスト専用のロゴレコードを生成します。
        String date = confirmed ? "\"2025-01-01\"" : "null";
        return "{\"assetId\":\"" + assetId + "\",\"role\":\"LOGO\",\"displayName\":\"Test Team\","
                + "\"description\":null,\"representative\":" + representative
                + ",\"displayOrder\":1,\"season\":null,\"category\":null,\"usage\":{" +
                "\"status\":\"" + (confirmed ? "CONFIRMED" : "UNCONFIRMED")
                + "\",\"sourceName\":\"Test source\",\"sourceUrl\":null,\"acquiredOn\":" + date
                + ",\"terms\":\"Test terms\",\"checkedOn\":" + date + ",\"internalNote\":null}}";
    }

    private void writePng(String relative, int width, int height) throws Exception {
        // 指定寸法のPNGをImageIOで生成し、一時ルートへ書き込みます。
        Path file = assetsRoot.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.write(file, pngBytes(width, height));
    }

    private byte[] sizedPng(int size) throws Exception {
        // 終端チャンクIENDの直前に私用の補助チャンクを挿入し、画素を増やさず容量を調整します。
        byte[] png = pngBytes(1, 1);
        int end = png.length - 12;
        int dataLength = size - png.length - 12;
        ByteBuffer result = ByteBuffer.allocate(size);
        result.put(png, 0, end).putInt(dataLength);
        int typeOffset = result.position();
        // PNGの私用補助チャンク名「raNd」を4バイトで記録します。
        result.put(new byte[] {'r', 'a', 'N', 'd'});
        result.position(result.position() + dataLength);

        // チャンク種別とゼロ埋めデータからCRCを計算し、元のIENDを復元します。
        CRC32 crc = new CRC32();
        crc.update(result.array(), typeOffset, 4 + dataLength);
        result.putInt((int) crc.getValue()).put(png, end, 12);
        return result.array();
    }

    private byte[] pngBytes(int width, int height) throws Exception {
        // Java標準ImageIOでテスト専用のPNGバイト列を生成します。
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            ImageIO.write(image, "png", output);
            return output.toByteArray();
        } finally {
            image.flush();
        }
    }

    private void writeBytes(String relative, byte[] content) throws Exception {
        // 拡張子偽装や破損PNG用のバイト列を外部画像テストルートへ書き込みます。
        Path file = assetsRoot.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.write(file, content);
    }

    @Configuration
    @EnableWebMvc
    @Import(MlbAssetWebConfiguration.class)
    static class TestConfiguration {

        @Bean
        MlbAssetsProperties testAssetsProperties() throws Exception {
            // テスト専用の隔離ルートを検証し、テスト構成内だけで配信を有効化します。
            assetsRoot = Files.createTempDirectory("mlb-assets-delivery-test-");
            Files.createDirectories(assetsRoot.resolve("images"));
            Files.createDirectories(assetsRoot.resolve("asset-information/teams"));
            Files.createDirectories(assetsRoot.resolve("asset-information/mlb"));
            MlbAssetsProperties properties = new MlbAssetsProperties();
            properties.setPath(assetsRoot.toString());
            return properties;
        }

        @Bean
        static BeanPostProcessor enableAssetsOnlyInThisTestContext() {
            // 本番には存在しないテスト構成内の初期化後処理でだけ画像配信ゲートを開けます。
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String beanName) {
                    if (bean instanceof MlbAssetsProperties properties) {
                        ReflectionTestUtils.setField(properties, "enabled", true);
                    }
                    return bean;
                }
            };
        }

        @Bean
        JsonMapper assetJsonMapper() {
            // JSON管理用テストServiceへ独立したJackson Mapperを渡します。
            return new JsonMapper();
        }

        @Bean
        MlbAssetCatalogService testCatalogService(MlbAssetsProperties properties, JsonMapper assetJsonMapper) {
            // 本番と同じカタログ検証処理を一時ファイルに対して構成します。
            return new MlbAssetCatalogService(properties, assetJsonMapper);
        }

        @Bean
        MlbAssetPathPolicy testPathPolicy(MlbAssetsProperties properties) {
            // テスト環境でも本番と同じファイル安全性・PNG検証を使います。
            return new MlbAssetPathPolicy(properties);
        }

        @Bean
        MlbAssetResourceResolver testResourceResolver(MlbAssetsProperties properties,
                MlbAssetCatalogService testCatalogService, MlbAssetPathPolicy testPathPolicy) {
            // HTTP要求も本番と同じResourceResolverで検査します。
            return new MlbAssetResourceResolver(properties, testCatalogService, testPathPolicy);
        }

        @Bean
        MlbAssetResolver testAssetResolver(MlbAssetCatalogService testCatalogService,
                MlbAssetPathPolicy testPathPolicy) {
            // 代表画像参照も同じカタログとPNGポリシーを利用します。
            return new MlbAssetResolver(testCatalogService, testPathPolicy);
        }

        @Bean
        MlbAssetModelAssembler testAssetModelAssembler(MlbAssetResolver testAssetResolver) {
            // テスト用ResolverをMLBロゴAssemblerへ接続します。
            return new MlbAssetModelAssembler(testAssetResolver);
        }
    }
}
