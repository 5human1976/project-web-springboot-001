package uechi.assets;

/**
 * 【ソースファイル名】
 * AssetEntry.java
 *
 * 【概要】
 * 1件の画像管理レコードとその表示情報を保持します。
 * 代表指定や利用条件の評価に必要な項目を型付きで提供します。
 *
 * 【作成日】2026-12-10
 * 【最終更新日】2026-12-10
 *
 * @author masa
 * @version 1.0
 */
public record AssetEntry(String assetId, AssetRole role, String displayName, String description,
        Boolean representative, Integer displayOrder, Integer season, String category, AssetUsage usage) {
}
