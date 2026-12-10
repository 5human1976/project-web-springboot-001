package uechi.assets;

import java.time.LocalDate;

/**
 * 【ソースファイル名】
 * AssetUsage.java
 *
 * 【概要】
 * 画像の取得元、利用条件、確認日などの手動管理情報を保持します。
 * 利用確認状態は管理情報として扱い、この型自体は配信を許可しません。
 *
 * 【作成日】2026-12-10
 * 【最終更新日】2026-12-10
 *
 * @author masa
 * @version 1.0
 */
public record AssetUsage(String status, String sourceName, String sourceUrl, LocalDate acquiredOn,
        String terms, LocalDate checkedOn, String internalNote) {
}
