package uechi.assets;

import java.nio.file.Path;

/**
 * 【ソースファイル名】
 * ResolvedImage.java
 *
 * 【概要】
 * パス・PNG検証を通過した画像の内部参照情報を保持します。
 * 物理パスはサーバー内部の配信処理にのみ使用します。
 *
 * 【作成日】2026-12-10
 * 【最終更新日】2026-12-10
 *
 * @author masa
 * @version 1.0
 */
record ResolvedImage(Path path, String relativeUrl) {
}
