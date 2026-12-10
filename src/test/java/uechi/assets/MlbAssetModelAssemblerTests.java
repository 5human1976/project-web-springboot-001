package uechi.assets;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;

/**
 * 【ソースファイル名】
 * MlbAssetModelAssemblerTests.java
 *
 * 【概要】
 * MLBロゴのModel組み立てを既存Resolverへ委譲することを確認します。
 *
 * 【作成日】2026-12-10
 * 【最終更新日】2026-12-10
 *
 * @author masa
 * @version 1.0
 */
class MlbAssetModelAssemblerTests {

    @Test
    void mlbLogoDelegatesToResolver() {
        // Resolverが返した参照情報を加工せず画面向けに返すことを確認します。
        MlbAssetResolver resolver = mock(MlbAssetResolver.class);
        AssetReference expected = new AssetReference("/assets/images/mlb/logos/primary/primary.png", "", true);
        when(resolver.resolveRepresentative(AssetType.MLB, "mlb", "")).thenReturn(expected);

        // MLBロゴ参照をAssembler経由で取得します。
        AssetReference actual = new MlbAssetModelAssembler(resolver).mlbLogo();

        // 既存Resolverを指定されたMLB識別子で利用し、同じ参照を返したことを確認します。
        assertSame(expected, actual);
        verify(resolver).resolveRepresentative(AssetType.MLB, "mlb", "");
    }
}
