package uechi.assets;

import java.util.Optional;

import org.springframework.stereotype.Service;

/**
 * 【ソースファイル名】
 * MlbAssetResolver.java
 *
 * 【概要】
 * カタログの代表画像候補と画像パス・PNG検証結果から画面向け参照情報を作成します。
 * 利用できない画像にはURLを返さず、altTextは常に提供します。
 *
 * 【作成日】2026-12-10
 * 【最終更新日】2026-12-10
 *
 * @author masa
 * @version 1.0
 */
@Service
public class MlbAssetResolver {

    private final MlbAssetCatalogService catalogService;
    private final MlbAssetPathPolicy pathPolicy;

    /**
     * カタログサービスと共通パス検証ポリシーを受け取ります。
     *
     * @param catalogService JSONカタログと代表指定の検証機能
     * @param pathPolicy 画像パス安全性とPNG検証機能
     */
    public MlbAssetResolver(MlbAssetCatalogService catalogService, MlbAssetPathPolicy pathPolicy) {
        // 代表選択と物理画像検証を既存の各責務へ委譲します。
        this.catalogService = catalogService;
        this.pathPolicy = pathPolicy;
    }

    /**
     * 利用確認済みの代表PNGが有効な場合に、画面向け画像参照情報を返します。
     * URLはコンテキストパスを含まないため、Thymeleaf URL式で生成してください。
     *
     * @param type エンティティ種別
     * @param entityId エンティティ識別子
     * @param altText 画像が利用できない場合にも表示する代替テキスト
     * @return 表示用参照情報。画像が使えない場合はavailable=false
     */
    public AssetReference resolveRepresentative(AssetType type, String entityId, String altText) {
        // まずカタログサービスの代表選択規則で一意な利用確認済み候補を取得します。
        Optional<AssetEntry> representative = catalogService.findRepresentative(type, entityId, AssetRole.LOGO);
        if (representative.isEmpty()) {
            return unavailable(altText);
        }

        // 候補の固定PNGパスと画像内容を検証し、成功した場合だけURLを返します。
        Optional<ResolvedImage> image = pathPolicy.resolve(type, entityId, representative.get().assetId());
        if (image.isEmpty()) {
            return unavailable(altText);
        }
        return new AssetReference(image.get().relativeUrl(), representative.get().displayName(), true);
    }

    private AssetReference unavailable(String altText) {
        // 画像URLを持たない安全な参照情報を返します。
        return new AssetReference(null, altText == null ? "" : altText, false);
    }
}
