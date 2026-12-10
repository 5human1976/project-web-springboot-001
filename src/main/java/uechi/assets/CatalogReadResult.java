package uechi.assets;

/**
 * 【ソースファイル名】
 * CatalogReadResult.java
 *
 * 【概要】
 * カタログ読み取りの成功結果または安全な失敗分類を保持します。
 * パッケージ内部で利用し、外部パスや例外詳細を公開しません。
 *
 * 【作成日】2026-12-10
 * 【最終更新日】2026-12-10
 *
 * @author masa
 * @version 1.0
 */
record CatalogReadResult(AssetCatalog catalog, String failureCode) {
    boolean isSuccess() {
        // カタログが存在する場合だけ読み取り成功として返します。
        return catalog != null;
    }
}
