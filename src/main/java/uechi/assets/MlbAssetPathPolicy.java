package uechi.assets;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.Optional;
import java.util.regex.Pattern;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

import org.springframework.stereotype.Component;

/**
 * 【ソースファイル名】
 * MlbAssetPathPolicy.java
 *
 * 【概要】
 * MLB、リーグ、球団ロゴの固定パスを構築し、ファイル安全性とPNG内容を検証します。
 * 初期対象外の種別、未許可パス、上限外または不正なPNGは拒否します。
 *
 * 【作成日】2026-12-10
 * 【最終更新日】2026-12-10
 *
 * @author masa
 * @version 1.0
 */
@Component
public class MlbAssetPathPolicy {

    private static final long MAX_FILE_SIZE = 5_242_880L;
    private static final int MAX_WIDTH = 2048;
    private static final int MAX_HEIGHT = 2048;
    private static final long MAX_PIXELS = 4_000_000L;
    private static final byte[] PNG_SIGNATURE = {(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a};
    private static final Pattern NUMERIC_ID = Pattern.compile("[1-9][0-9]{0,18}");
    private static final Pattern ASSET_ID = Pattern.compile("[a-z][a-z0-9-]{0,47}");

    private final MlbAssetsProperties properties;

    /**
     * 画像管理ルートを受け取り、既存の安全な外部パス解決機能を利用します。
     *
     * @param properties 検証済み外部画像ルートと画像ファイル解決機能
     */
    public MlbAssetPathPolicy(MlbAssetsProperties properties) {
        // 既存設定Beanへ委譲し、リンクや実パスの検証を重複実装しません。
        this.properties = properties;
    }

    /**
     * 許可されたロゴ画像の固定パスを構築し、安全性とPNG内容を検証します。
     * 外部画像機能が無効または検証に失敗した場合は空を返します。
     *
     * @param type MLB、リーグ、球団の種別
     * @param entityId 種別に対応するエンティティ識別子
     * @param assetId カタログに登録された画像識別子
     * @return 検証済み内部画像参照。失敗時は空
     */
    public Optional<ResolvedImage> resolve(AssetType type, String entityId, String assetId) {
        // 本番安全性確認が完了していない間は、ファイル参照を一切許可しません。
        if (!properties.isEnabled() || !isValidEntityId(type, entityId) || assetId == null
                || !ASSET_ID.matcher(assetId).matches()) {
            return Optional.empty();
        }

        // 許可された種別の固定構造だけで相対パスと公開用URLパスを組み立てます。
        String relativePath = buildRelativePath(type, entityId, assetId);
        if (relativePath == null) {
            return Optional.empty();
        }
        try {
            // 外部設定Beanに許可ルート、祖先、中間ディレクトリ、通常ファイルを検証させます。
            Path imagePath = properties.resolveImageFile(relativePath);
            byte[] content = readBounded(imagePath);

            // PNG署名と画像寸法をデコード前に確認し、最後にPNGデコードを検証します。
            if (!hasPngSignature(content) || !isValidPng(content)) {
                return Optional.empty();
            }
            return Optional.of(new ResolvedImage(imagePath, "/assets/images/" + relativePath.replace('\\', '/')));
        } catch (IOException | RuntimeException exception) {
            // 外部パスや例外詳細を呼び出し元へ漏らさず画像なしとして返します。
            return Optional.empty();
        }
    }

    private boolean isValidEntityId(AssetType type, String entityId) {
        // MLB固定値または正規化された正の整数IDだけを受け入れます。
        if (type == AssetType.MLB) {
            return "mlb".equals(entityId);
        }
        if (type != AssetType.LEAGUE && type != AssetType.TEAM || entityId == null
                || !NUMERIC_ID.matcher(entityId).matches()) {
            return false;
        }
        try {
            return Long.parseLong(entityId) > 0;
        } catch (NumberFormatException exception) {
            return false;
        }
    }

    private String buildRelativePath(AssetType type, String entityId, String assetId) {
        // ファイル名はprimary.pngに固定し、任意のJSONパスを組み立てに使用しません。
        return switch (type) {
            case MLB -> "mlb/logos/" + assetId + "/primary.png";
            case LEAGUE -> "leagues/" + entityId + "/logos/" + assetId + "/primary.png";
            case TEAM -> "teams/" + entityId + "/logos/" + assetId + "/primary.png";
        };
    }

    private byte[] readBounded(Path imagePath) throws IOException {
        // ファイルサイズを読み取り前に確認し、読み取り中も5MiBを超えないよう制限します。
        if (Files.size(imagePath) > MAX_FILE_SIZE) {
            throw new IOException("画像サイズが上限を超えています。");
        }
        try (InputStream input = Files.newInputStream(imagePath, LinkOption.NOFOLLOW_LINKS);
                ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int total = 0;
            int count;
            while ((count = input.read(buffer)) != -1) {
                total += count;
                if (total > MAX_FILE_SIZE) {
                    throw new IOException("画像サイズが上限を超えています。");
                }
                output.write(buffer, 0, count);
            }
            return output.toByteArray();
        }
    }

    private boolean hasPngSignature(byte[] content) {
        // PNG仕様の先頭8バイトと完全一致することを確認します。
        if (content.length < PNG_SIGNATURE.length) {
            return false;
        }
        for (int index = 0; index < PNG_SIGNATURE.length; index++) {
            if (content[index] != PNG_SIGNATURE[index]) {
                return false;
            }
        }
        return true;
    }

    private boolean isValidPng(byte[] content) throws IOException {
        // ImageIO Readerで寸法を確認してから、画素数上限内の画像をデコードします。
        try (ImageInputStream imageInput = ImageIO.createImageInputStream(new ByteArrayInputStream(content))) {
            if (imageInput == null) {
                return false;
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(imageInput);
            if (!readers.hasNext()) {
                return false;
            }

            // Readerを確実に解放し、異常寸法の画像をデコード前に拒否します。
            ImageReader reader = readers.next();
            try {
                reader.setInput(imageInput, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                long pixels = (long) width * height;
                if (width <= 0 || height <= 0 || width > MAX_WIDTH || height > MAX_HEIGHT || pixels > MAX_PIXELS) {
                    return false;
                }
                return reader.read(0) != null;
            } finally {
                reader.dispose();
            }
        }
    }
}
