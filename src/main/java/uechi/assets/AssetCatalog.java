package uechi.assets;

import java.util.List;

/**
 * 【ソースファイル名】
 * AssetCatalog.java
 *
 * 【概要】
 * 1エンティティ分の画像管理JSONを保持します。
 * スキーマ版、対象種別、識別子、画像レコードを提供します。
 *
 * 【作成日】2026-12-10
 * 【最終更新日】2026-12-10
 *
 * @author masa
 * @version 1.0
 */
public record AssetCatalog(Integer schemaVersion, AssetType entityType, String entityId, List<AssetEntry> assets) {
    public AssetCatalog {
        // 呼び出し元による変更で読み取り結果が変わらないよう、レコード一覧を複製します。
        assets = List.copyOf(assets);
    }
}
