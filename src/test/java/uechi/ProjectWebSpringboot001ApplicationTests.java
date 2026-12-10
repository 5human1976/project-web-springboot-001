package uechi;

import static org.junit.jupiter.api.Assertions.*;

import java.net.http.HttpClient;
import java.time.Duration;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.test.util.ReflectionTestUtils;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import uechi.assets.MlbAssetsProperties;

/**
 * 【ソースファイル名】
 * ProjectWebSpringboot001ApplicationTests.java
 *
 * 【概要】
 * Spring Bootのアプリケーションコンテキストが正常に読み込まれることを確認するテストクラスです。
 * アプリケーションの設定や依存関係による初期化エラーの検出に使用します。
 *
 * 【作成日】2026-09-23
 * 【最終更新日】2026-12-09
 *
 * @author masa
 * @version 1.0
 */
@SpringBootTest
class ProjectWebSpringboot001ApplicationTests {
    @Autowired
    private ApplicationContext context;

    @Autowired
    private MlbAssetsProperties mlbAssetsProperties;

    @Test
    void sharesSingleHttpClientWithTenSecondConnectTimeout() {
        // HTTPクライアントが1つだけ登録され、接続タイムアウトが10秒であることを確認します。
        var clients = context.getBeansOfType(HttpClient.class);
        assertEquals(1, clients.size());
        var client = clients.get("mlbHttpClient");
        assertNotNull(client);
        assertEquals(Duration.ofSeconds(10), client.connectTimeout().orElseThrow());

        // 5つのServiceに同一オブジェクトが注入されることを確認します。
        for (Class<?> type : new Class<?>[] {MlbGameService.class, MlbPlayerService.class,
                MlbTeamService.class, MlbStandingsService.class, MlbPostseasonService.class}) {
            assertSame(client, ReflectionTestUtils.getField(context.getBean(type), "httpClient"));
        }
    }

	/**
	 * アプリケーションコンテキストが正常に初期化できることを確認します。
	 */
	@Test
	void contextLoads() {
		// Springコンテキストの読み込みと、外部画像設定Beanの登録を確認します。
		assertNotNull(mlbAssetsProperties);
		assertEquals("", mlbAssetsProperties.getPath());
		assertNull(mlbAssetsProperties.getRoot());
		assertFalse(mlbAssetsProperties.isEnabled());
	}

}
