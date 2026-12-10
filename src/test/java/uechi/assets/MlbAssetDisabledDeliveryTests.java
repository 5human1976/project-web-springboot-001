package uechi.assets;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 【ソースファイル名】
 * MlbAssetDisabledDeliveryTests.java
 *
 * 【概要】
 * 通常のSpring Boot構成で外部画像配信が無効のままであることを確認します。
 * 無効時の直接URLが404およびno-storeとなることを検証します。
 *
 * 【作成日】2026-12-10
 * 【最終更新日】2026-12-10
 *
 * @author masa
 * @version 1.0
 */
@SpringBootTest
@AutoConfigureMockMvc
class MlbAssetDisabledDeliveryTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private MlbAssetsProperties properties;

    @Test
    void keepsProductionImageDeliveryDisabledAndReturnsNoStoreNotFound() throws Exception {
        // 通常のアプリケーション設定では画像機能を無効に保ち、URLアクセスを拒否します。
        assertFalse(properties.isEnabled());
        mockMvc.perform(get("/assets/images/teams/119/logos/primary/primary.png"))
                .andExpect(status().isNotFound())
                .andExpect(result -> assertTrue(result.getResponse().getHeader("Cache-Control").contains("no-store")));
    }
}
