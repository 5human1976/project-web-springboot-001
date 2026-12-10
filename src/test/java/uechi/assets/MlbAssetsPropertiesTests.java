package uechi.assets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.abort;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.boot.web.server.WebServer;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ApplicationContext;
import org.springframework.context.support.StaticApplicationContext;
import org.springframework.mock.env.MockEnvironment;

/**
 * 【ソースファイル名】
 * MlbAssetsPropertiesTests.java
 *
 * 【概要】
 * 外部画像ルートの設定バインド、ディレクトリ検証、安全性ゲートを確認します。
 * 一時ディレクトリだけを使い、検証失敗が画像機能の無効化に限定されることを確認します。
 *
 * 【作成日】2026-12-09
 * 【最終更新日】2026-12-11
 *
 * @author masa
 * @version 1.0
 */
class MlbAssetsPropertiesTests {

    @TempDir
    Path temporaryDirectory;

    @Test
    void leavesImageFeatureDisabledWhenPathIsNotSpecified() throws Exception {
        // 設定未指定の初期状態では起動を妨げず、画像機能を無効にします。
        MlbAssetsProperties properties = new MlbAssetsProperties();
        properties.afterPropertiesSet();
        assertNull(properties.getRoot());
        assertFalse(properties.isEnabled());
    }

    @Test
    void leavesImageFeatureDisabledForEmptyAndWhitespacePaths() throws Exception {
        // 空文字と空白文字を未設定と同じ無効状態として扱います。
        for (String path : new String[] {"", "   ", "\t"}) {
            MlbAssetsProperties properties = new MlbAssetsProperties();
            properties.setPath(path);
            properties.afterPropertiesSet();
            assertNull(properties.getRoot());
            assertFalse(properties.isEnabled());
        }
    }

    @Test
    void validatesAbsoluteRootAndRequiredDirectoriesWithoutLaunchContext() throws Exception {
        // 必須ディレクトリを検証し、起動方式が不明な単体構成では配信を無効に保ちます。
        Path configuredRoot = createAssetDirectories("valid-root");
        MlbAssetsProperties properties = propertiesFor(configuredRoot.toString());
        assertEquals(configuredRoot.toRealPath(), properties.getRoot());
        assertFalse(properties.isEnabled());
    }

    @Test
    void rejectsRelativePathWithoutFailingInitialization() throws Exception {
        // 相対パスを拒否し、初期化処理が例外で終了しないことを確認します。
        MlbAssetsProperties properties = propertiesFor("relative/assets");
        assertNull(properties.getRoot());
        assertFalse(properties.isEnabled());
    }

    @Test
    void rejectsInvalidPathTextWithoutFailingInitialization() throws Exception {
        // Windowsで無効なNUL文字を含むパスを拒否し、画像機能を無効にします。
        MlbAssetsProperties properties = propertiesFor(temporaryDirectory.toString() + "\u0000bad");
        assertNull(properties.getRoot());
        assertFalse(properties.isEnabled());
    }

    @Test
    void rejectsMissingRootWithoutFailingInitialization() throws Exception {
        // 存在しない絶対パスを拒否して起動継続状態を保ちます。
        MlbAssetsProperties properties = propertiesFor(
                temporaryDirectory.resolve("not-created").toAbsolutePath().toString());
        assertNull(properties.getRoot());
        assertFalse(properties.isEnabled());
    }

    @Test
    void rejectsFileInsteadOfDirectory() throws Exception {
        // 外部ルートとして通常ファイルを指定した場合は拒否します。
        Path file = Files.createFile(temporaryDirectory.resolve("asset-root-file"));
        MlbAssetsProperties properties = propertiesFor(file.toString());
        assertNull(properties.getRoot());
        assertFalse(properties.isEnabled());
    }

    @Test
    void rejectsMissingImagesDirectory() throws Exception {
        // imagesディレクトリがない場合はrootを保持しません。
        Path root = Files.createDirectory(temporaryDirectory.resolve("missing-images"));
        Files.createDirectory(root.resolve("asset-information"));
        MlbAssetsProperties properties = propertiesFor(root.toString());
        assertNull(properties.getRoot());
        assertFalse(properties.isEnabled());
    }

    @Test
    void rejectsMissingAssetInformationDirectory() throws Exception {
        // asset-informationディレクトリがない場合はrootを保持しません。
        Path root = Files.createDirectory(temporaryDirectory.resolve("missing-information"));
        Files.createDirectory(root.resolve("images"));
        MlbAssetsProperties properties = propertiesFor(root.toString());
        assertNull(properties.getRoot());
        assertFalse(properties.isEnabled());
    }

    @Test
    void bindsPathUsingSpringBootBinder() throws Exception {
        // Spring Boot Binderがmlb.assets.pathをString pathへ設定することを確認します。
        Path root = createAssetDirectories("bound-root");
        var source = new MapConfigurationPropertySource(Map.of("mlb.assets.path", root.toString()));
        MlbAssetsProperties properties = new Binder(source)
                .bind("mlb.assets", Bindable.of(MlbAssetsProperties.class)).get();
        assertEquals(root.toString(), properties.getPath());

        // バインド後の初期化で外部ルートを検証し、配信は無効のままにします。
        properties.afterPropertiesSet();
        assertEquals(root.toRealPath(), properties.getRoot());
        assertFalse(properties.isEnabled());
    }

    @Test
    void rejectsSymbolicLinkWhenTheOperatingSystemAllowsCreatingOne() throws Exception {
        // 一時領域に作成できる場合だけシンボリックリンクの拒否を確認します。
        Path targetRoot = createAssetDirectories("symlink-target");
        Path linkRoot = temporaryDirectory.resolve("symlink-root");
        try {
            Files.createSymbolicLink(linkRoot, targetRoot);
        } catch (IOException | UnsupportedOperationException | SecurityException exception) {
            // 権限やOS制約でリンクを作れない場合は未実施として明示的にスキップします。
            abort("シンボリックリンク作成権限または対応機能がないため未実施: "
                    + exception.getClass().getSimpleName());
        }

        // rootがリンクの場合に検証を拒否することを確認します。
        MlbAssetsProperties properties = propertiesFor(linkRoot.toString());
        assertNull(properties.getRoot());
        assertFalse(properties.isEnabled());
    }

    @Test
    void rejectsJunctionWhenTheOperatingSystemAllowsCreatingOne() throws Exception {
        // Windowsのmklink /Jで一時junctionを作成し、権限不足は未実施として扱います。
        Path targetRoot = createAssetDirectories("junction-target");
        Path junctionRoot = temporaryDirectory.resolve("junction-root");
        String command = "mklink /J \"" + junctionRoot + "\" \"" + targetRoot + "\"";
        Process process;
        try {
            process = new ProcessBuilder("cmd.exe", "/c", command).redirectErrorStream(true).start();
        } catch (IOException exception) {
            // Windowsコマンドを起動できない環境ではjunction検証をスキップします。
            abort("cmd.exeを起動できないためjunction検証は未実施です。");
            return;
        }

        // junction作成が拒否された環境では成功扱いにせずスキップします。
        byte[] output = process.getInputStream().readAllBytes();
        int exitCode = process.waitFor();
        if (exitCode != 0 || !Files.exists(junctionRoot, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            abort("junction作成が許可されないため未実施です。");
        }

        // 作成できたjunctionはisOtherまたは実パス差異によって拒否されることを確認します。
        MlbAssetsProperties properties = propertiesFor(junctionRoot.toString());
        assertNull(properties.getRoot(), new String(output, java.nio.charset.StandardCharsets.UTF_8));
        assertFalse(properties.isEnabled());
    }

    @Test
    void keepsImageFeatureDisabledWhenEmbeddedLoopbackConditionsAreMissing() throws Exception {
        // 正常なrootだけでは有効化せず、組み込みloopback起動条件を別途要求します。
        MlbAssetsProperties properties = propertiesFor(createAssetDirectories("safety-gate").toString());
        assertNotNull(properties.getRoot());
        assertFalse(properties.isEnabled());
    }

    @Test
    void enablesOnlyForValidatedRootAndEmbeddedLoopbackServer() throws Exception {
        // 検証済みroot、組み込みServlet WebServer、127.0.0.1の条件がそろう場合だけ有効にします。
        MlbAssetsProperties properties = propertiesForLaunch(
                createAssetDirectories("embedded-loopback").toString(), "127.0.0.1", embeddedContext());
        assertNotNull(properties.getRoot());
        assertTrue(properties.isEnabled());
    }

    @Test
    void keepsFeatureDisabledWhenServerAddressIsMissing() throws Exception {
        // server.addressが未設定の場合は、既定の全インターフェース待受を許可しません。
        MlbAssetsProperties properties = propertiesForLaunch(
                createAssetDirectories("missing-address").toString(), null, embeddedContext());
        assertFalse(properties.isEnabled());
    }

    @Test
    void rejectsWildcardAndNonLoopbackServerAddresses() throws Exception {
        // ワイルドカードやloopback以外のアドレスでは画像機能を無効にします。
        for (String address : new String[] {"0.0.0.0", "192.168.1.10", "localhost", "::1"}) {
            MlbAssetsProperties properties = propertiesForLaunch(
                    createAssetDirectories("address-" + address.replace(':', '-').replace('.', '-')).toString(),
                    address, embeddedContext());
            assertFalse(properties.isEnabled(), address);
        }
    }

    @Test
    void keepsFeatureDisabledForExternalServletContainerContext() throws Exception {
        // 組み込みWebServerを持たない外部サーブレットコンテナ相当のContextを拒否します。
        MlbAssetsProperties properties = propertiesForLaunch(
                createAssetDirectories("external-container").toString(), "127.0.0.1", new StaticApplicationContext());
        assertNotNull(properties.getRoot());
        assertFalse(properties.isEnabled());
    }

    @Test
    void keepsFeatureDisabledWhenEmbeddedServerCannotBeConfirmed() throws Exception {
        // ServletWebServerApplicationContextでもWebServerを取得できない場合は無効にします。
        ServletWebServerApplicationContext context = mock(ServletWebServerApplicationContext.class);
        when(context.getWebServer()).thenReturn(null);
        MlbAssetsProperties properties = propertiesForLaunch(
                createAssetDirectories("unknown-server").toString(), "127.0.0.1", context);
        assertFalse(properties.isEnabled());
    }

    @Test
    void rejectsAttributeAndRealPathFailuresWithoutFailingInitialization() throws Exception {
        // 属性取得や実パス取得ができない不存在パスを拒否し、無効状態を維持します。
        MlbAssetsProperties properties = propertiesFor(
                temporaryDirectory.resolve("unavailable-root").toAbsolutePath().toString());
        assertNull(properties.getRoot());
        assertFalse(properties.isEnabled());
    }

    private MlbAssetsProperties propertiesFor(String path) throws Exception {
        // 設定値を設定してBean初期化処理を実行した状態を返します。
        MlbAssetsProperties properties = new MlbAssetsProperties();
        properties.setPath(path);
        properties.afterPropertiesSet();
        return properties;
    }

    private MlbAssetsProperties propertiesForLaunch(String path, String address, ApplicationContext context)
            throws Exception {
        // 起動方式と解決済み待受アドレスを与えて外部ルート検証を実行します。
        MlbAssetsProperties properties = new MlbAssetsProperties();
        properties.setPath(path);
        properties.setApplicationContext(context);
        MockEnvironment environment = new MockEnvironment();
        if (address != null) {
            environment.setProperty("server.address", address);
        }
        properties.setEnvironment(environment);
        properties.afterPropertiesSet();
        return properties;
    }

    private ApplicationContext embeddedContext() {
        // 組み込みWebServerを持つSpring Boot Servlet Contextをテスト用に構成します。
        ServletWebServerApplicationContext context = mock(ServletWebServerApplicationContext.class);
        when(context.getWebServer()).thenReturn(mock(WebServer.class));
        return context;
    }

    private Path createAssetDirectories(String name) throws IOException {
        // 一時領域内に外部ルートと必須の二つのディレクトリを作成します。
        Path root = Files.createDirectory(temporaryDirectory.resolve(name));
        Files.createDirectory(root.resolve("images"));
        Files.createDirectory(root.resolve("asset-information"));
        return root;
    }
}
