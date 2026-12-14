package uechi.assets;

import org.springframework.stereotype.Component;

/**
 * 【ソースファイル名】
 * MlbAssetModelAssembler.java
 *
 * 【概要】
 * 共通ヘッダーのMLBロゴ、リーグロゴ、球団ロゴの参照情報を組み立てます。
 * JSONやPNGの選択・検証は既存のMlbAssetResolverへ委譲します。
 *
 * 【作成日】2026-12-10
 * 【最終更新日】2026-12-14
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

    /**
     * リーグ見出し用の代表ロゴを取得します。
     *
     * @param leagueId MLBのリーグID
     * @return 利用可能なロゴの参照情報。利用できない場合はURLなしの参照情報
     */
    public AssetReference leagueLogo(int leagueId) {
        // リーグごとの代表画像の選択と利用条件・PNGの検証をResolverに委譲します。
        return assetResolver.resolveRepresentative(AssetType.LEAGUE, Integer.toString(leagueId), "");
    }

    /**
     * 球団ごとの利用確認済み代表ロゴを取得します。
     *
     * @param teamId MLBの球団ID
     * @return 球団ロゴの参照情報。利用できない場合はURLなしの参照情報
     */
    public AssetReference teamLogo(long teamId) {
        // 球団IDに対応する代表画像の選択と利用条件・PNGの検証をResolverに委譲します。
        return assetResolver.resolveRepresentative(AssetType.TEAM, Long.toString(teamId), "");
    }
}
