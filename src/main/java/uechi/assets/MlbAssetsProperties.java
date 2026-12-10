package uechi.assets;

import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.web.server.WebServer;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.context.EnvironmentAware;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * 【ソースファイル名】
 * MlbAssetsProperties.java
 *
 * 【概要】
 * 外部画像管理ルートの設定値を受け取り、ディレクトリ構成と安全性を検証します。
 * 検証済みルートと組み込みWebサーバーのloopback設定を確認して画像機能の有効状態を決めます。
 *
 * 【作成日】2026-12-09
 * 【最終更新日】2026-12-10
 *
 * @author masa
 * @version 1.0
 */
@Component
@ConfigurationProperties(prefix = "mlb.assets")
public class MlbAssetsProperties implements InitializingBean, ApplicationContextAware, EnvironmentAware {

    private static final Logger logger = LoggerFactory.getLogger(MlbAssetsProperties.class);

    // 外部設定から受け取る画像管理ルートの文字列を保持します。
    private String path = "";

    // 検証に成功した外部画像ルートを保持します。
    private Path root;

    // Spring Bootの起動コンテキストと設定値を起動時に確認します。
    private ApplicationContext applicationContext;
    private Environment environment;

    // 有効条件をすべて満たすまでは画像機能を無効にします。
    private boolean enabled = false;

    /**
     * 起動方式を判定するためのApplicationContextを受け取ります。
     *
     * @param applicationContext Springが生成したアプリケーションコンテキスト
     */
    @Override
    public void setApplicationContext(ApplicationContext applicationContext) {
        // 組み込みWebサーバーの有無を確認できるようコンテキストを保持します。
        this.applicationContext = applicationContext;
    }

    /**
     * server.addressの解決済み設定を確認するEnvironmentを受け取ります。
     *
     * @param environment Springが解決したアプリケーション設定
     */
    @Override
    public void setEnvironment(Environment environment) {
        // 起動引数や環境変数を含むserver.addressの最終値を確認できるよう保持します。
        this.environment = environment;
    }

    /**
     * 外部画像ルートの設定値を返します。
     *
     * @return 外部画像ルートの設定文字列
     */
    public String getPath() {
        // Springの設定バインドで保持した値を返します。
        return path;
    }

    /**
     * 外部画像ルートの設定値を受け取ります。
     *
     * @param path application.propertiesまたは環境変数から受け取る外部画像ルート
     */
    public void setPath(String path) {
        // 外部設定値をそのまま保持し、検証はBean初期化後に行います。
        this.path = path;
    }

    /**
     * 検証に成功した外部画像ルートを返します。
     *
     * @return 検証済みルート。設定未指定または検証失敗時はnull
     */
    public Path getRoot() {
        // 検証済みルートまたは未設定状態を返します。
        return root;
    }

    /**
     * 外部画像機能の有効状態を返します。
     *
     * @return 検証済みルートと組み込みloopback起動条件を満たす場合はtrue
     */
    public boolean isEnabled() {
        // 起動条件の検証結果を反映した画像機能の状態を返します。
        return enabled;
    }

    /**
     * 設定値と必要ディレクトリを検証し、ルート・起動方式・loopback設定から有効状態を決めます。
     * 検証失敗や条件を確認できない場合は起動を継続し、画像機能だけを無効にします。
     *
     */
    @Override
    public void afterPropertiesSet() {
        // 前回値を残さないよう、検証開始時に画像機能を無効状態へ戻します。
        root = null;
        enabled = false;

        // 設定未指定や空白のみの場合は通常の無効状態として扱います。
        if (path == null || path.isBlank()) {
            return;
        }

        try {
            // 外部ルートと必須サブディレクトリを検証してルートを保持します。
            root = validateRoot(path);

            // 組み込みサーバーと127.0.0.1の両方を確認できた場合だけ画像機能を有効にします。
            enabled = isEmbeddedLoopbackLaunch();
            if (enabled) {
                logger.info("外部画像ルートと組み込みloopback起動設定を確認しました。");
            } else {
                logger.info("画像配信の有効条件を確認できないため、画像機能を無効にします。");
            }
        } catch (IOException | RuntimeException exception) {
            // 不正設定の分類だけを記録し、パスや例外詳細をログへ出しません。
            root = null;
            enabled = false;
            logger.warn("外部画像ルートの検証に失敗しました。画像機能を無効にします。原因分類={}",
                    classifyFailure(exception));
        }
    }

    private boolean isEmbeddedLoopbackLaunch() {
        // 組み込みServlet WebServerが生成されていない起動方式は拒否します。
        if (!(applicationContext instanceof ServletWebServerApplicationContext webContext)) {
            return false;
        }
        WebServer webServer = webContext.getWebServer();
        if (webServer == null || environment == null) {
            return false;
        }

        // 解決済み待受アドレスが明示したIPv4 loopbackと完全一致する場合だけ許可します。
        return "127.0.0.1".equals(environment.getProperty("server.address"));
    }

    /**
     * 検証済みの管理情報ルート配下から、安全性を確認した通常ファイルを解決します。
     * 相対パスは管理情報ディレクトリ内に限定し、リンクや特殊ファイルは拒否します。
     *
     * @param relativePath 管理情報ルートからの相対パス
     * @return 読み取り対象として検証したファイルパス
     * @throws IOException ファイルや属性を安全に確認できない場合
     */
    public Path resolveAssetInformationFile(String relativePath) throws IOException {
        // 管理情報ディレクトリだけを許可ルートに指定して共通検証へ渡します。
        return resolveManagedFile("asset-information", relativePath);
    }

    /**
     * 検証済みの画像ルート配下から、安全性を確認した通常ファイルを解決します。
     * 画像のパス構築とPNG検証は呼び出し側の画像ポリシーに委ねます。
     *
     * @param relativePath 画像ルートからの相対パス
     * @return 読み取り対象として検証したファイルパス
     * @throws IOException ファイルや属性を安全に確認できない場合
     */
    public Path resolveImageFile(String relativePath) throws IOException {
        // 画像ディレクトリだけを許可ルートに指定して共通検証へ渡します。
        return resolveManagedFile("images", relativePath);
    }

    private Path resolveManagedFile(String directoryName, String relativePath) throws IOException {
        // 検証済みルートがない場合は、管理情報ファイルを解決しません。
        if (root == null || relativePath == null || relativePath.isBlank()) {
            throw new IOException("外部ファイルルートを利用できません。");
        }

        // 相対パスを正規化し、管理情報ディレクトリの外へ出る指定を拒否します。
        Path relative = Path.of(relativePath);
        if (relative.isAbsolute() || relative.normalize().startsWith("..")) {
            throw new IOException("許可されていない管理情報パスです。");
        }
        Path allowedRoot = root.resolve(directoryName);
        Path candidate = allowedRoot.resolve(relative).normalize();
        if (!candidate.startsWith(allowedRoot)) {
            throw new IOException("許可されていない外部ファイルパスです。");
        }

        // 許可ルートから親ディレクトリまでを通常ディレクトリとして再確認します。
        validateDirectoryChain(allowedRoot);
        validateDirectoryChain(candidate.getParent());

        // NOFOLLOW_LINKSで対象を調べ、通常ファイルと読み取り可能性を確認します。
        BasicFileAttributes attributes = Files.readAttributes(candidate, BasicFileAttributes.class,
                LinkOption.NOFOLLOW_LINKS);
        if (attributes.isSymbolicLink() || attributes.isOther() || !attributes.isRegularFile()
                || !Files.isReadable(candidate)) {
            throw new IOException("通常の読み取り可能ファイルではありません。");
        }

        // 実パスとリンクを追跡しないパスが一致し、許可ルート内にあることを確認します。
        Path realPath = candidate.toRealPath();
        Path noFollowRealPath = candidate.toRealPath(LinkOption.NOFOLLOW_LINKS);
        Path realAllowedRoot = allowedRoot.toRealPath(LinkOption.NOFOLLOW_LINKS);
        if (!realPath.equals(noFollowRealPath) || !realPath.startsWith(realAllowedRoot)) {
            throw new IOException("許可領域外またはリンクを含むパスです。");
        }
        return candidate;
    }

    private Path validateRoot(String configuredPath) throws IOException {
        // 設定文字列をPathへ変換し、空値と相対パスを拒否します。
        if (configuredPath == null || configuredPath.isBlank()) {
            throw new IllegalArgumentException("設定値が空です。");
        }
        Path configuredRoot = Path.of(configuredPath.strip());
        if (!configuredRoot.isAbsolute()) {
            throw new IllegalArgumentException("絶対パスではありません。");
        }

        // 正規化したルートまでの全階層を通常ディレクトリとして検証します。
        Path normalizedRoot = configuredRoot.normalize();
        validateDirectoryChain(normalizedRoot);

        // 画像と管理情報の両ディレクトリが安全な通常ディレクトリであることを確認します。
        Path imagesDirectory = normalizedRoot.resolve("images");
        Path informationDirectory = normalizedRoot.resolve("asset-information");
        validateDirectoryChain(imagesDirectory);
        validateDirectoryChain(informationDirectory);

        // 検証済みルートを絶対パスとして返します。
        return normalizedRoot.toRealPath(LinkOption.NOFOLLOW_LINKS);
    }

    private void validateDirectoryChain(Path directory) throws IOException {
        // ファイルシステムのルートが取得できる絶対パスであることを確認します。
        Path fileSystemRoot = directory.getRoot();
        if (fileSystemRoot == null) {
            throw new IllegalArgumentException("ファイルシステムルートを取得できません。");
        }

        // 祖先から対象まで一階層ずつ検査し、途中のリンクや特殊ファイルを拒否します。
        Path current = fileSystemRoot;
        validateDirectory(current);
        for (Path segment : directory) {
            current = current.resolve(segment);
            validateDirectory(current);
        }
    }

    private void validateDirectory(Path directory) throws IOException {
        // NOFOLLOW_LINKSで属性を取得し、リンク・特殊ファイル・通常ディレクトリ以外を拒否します。
        BasicFileAttributes attributes = Files.readAttributes(directory, BasicFileAttributes.class,
                LinkOption.NOFOLLOW_LINKS);
        if (attributes.isSymbolicLink() || attributes.isOther() || !attributes.isDirectory()) {
            throw new IllegalArgumentException("通常ディレクトリではありません。");
        }

        // 読み取り権限がないディレクトリを拒否します。
        if (!Files.isReadable(directory)) {
            throw new AccessDeniedException("ディレクトリを読み取れません。");
        }

        // 通常パスとリンクを追跡しない実パスの差を確認し、解決不能も拒否します。
        Path realPath = directory.toRealPath();
        Path noFollowRealPath = directory.toRealPath(LinkOption.NOFOLLOW_LINKS);
        if (!realPath.equals(noFollowRealPath)) {
            throw new IllegalArgumentException("リンクを含むパスです。");
        }
    }

    private String classifyFailure(Exception exception) {
        // 例外の種類から詳細を含まない原因分類を返します。
        if (exception instanceof InvalidPathException) {
            return "INVALID_PATH";
        }
        if (exception instanceof NoSuchFileException) {
            return "MISSING_DIRECTORY";
        }
        if (exception instanceof AccessDeniedException || exception instanceof SecurityException) {
            return "ACCESS_DENIED";
        }
        if (exception instanceof IllegalArgumentException) {
            return "INVALID_OR_UNSAFE_PATH";
        }
        return "PATH_VALIDATION_FAILURE";
    }
}
