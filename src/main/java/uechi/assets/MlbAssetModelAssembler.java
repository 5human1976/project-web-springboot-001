package uechi.assets;

import org.springframework.stereotype.Component;

/**
 * 【ソースファイル名】
 * MlbAssetModelAssembler.java
 *
 * 【概要】
 * 共通ヘッダーに表示するMLBロゴの参照情報を組み立てます。
 * JSONやPNGの選択・検証は既存のMlbAssetResolverへ委譲します。
 *
 * 【作成日】2026-12-10
 * 【最終更新日】2026-12-10
 *
 * @author masa
 * @version 1.0
 */
@Component
public class MlbAssetModelAssembler {

    private final MlbAssetResolver assetResolver;

    /**
     * 共通ロゴの参照処理を行うResolverを受け取ります。
     *
     * @param assetResolver JSONカタログ、代表画像、画像パスを検証するResolver
     */
    public MlbAssetModelAssembler(MlbAssetResolver assetResolver) {
        // ロゴ参照処理を既存Resolverへ委譲できるよう依存関係を保持します。
        this.assetResolver = assetResolver;
    }

    /**
     * 共通ヘッダー用のMLBロゴ参照情報を返します。
     * MLBロゴが利用できない場合はURLなしの画像なし参照を返します。
     *
     * @return MLBロゴの表示参照情報
     */
    public AssetReference mlbLogo() {
        // MLBエンティティのLOGO代表画像を既存Resolverで選択・検証します。
        return assetResolver.resolveRepresentative(AssetType.MLB, "mlb", "");
    }
}
