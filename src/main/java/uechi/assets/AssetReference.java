package uechi.assets;

/**
 * 【ソースファイル名】
 * AssetReference.java
 *
 * 【概要】
 * 画面に渡す画像URL、代替テキスト、利用可能状態を保持します。
 * URLはアプリケーション相対のパスであり、ThymeleafのURL式でコンテキストパスを付与します。
 *
 * 【作成日】2026-12-10
 * 【最終更新日】2026-12-10
 *
 * @author masa
 * @version 1.0
 */
public record AssetReference(String url, String altText, boolean available) {
    public AssetReference {
        // 画像が使えない場合に壊れたURLが画面へ渡らないよう、URLを空にします。
        if (!available) {
            url = null;
        }
    }
}
