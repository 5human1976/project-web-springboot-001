package uechi;

import java.net.http.HttpClient;
import java.time.Duration;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 【ソースファイル名】
 * MlbHttpClientConfig.java
 *
 * 【概要】
 * MLBの各Serviceで共有するHTTPクライアントをSpring Beanとして登録します。
 * 接続タイムアウトを10秒に設定し、通信条件を統一します。
 *
 * 【作成日】2026-11-29
 * 【最終更新日】2026-11-29
 *
 * @author masa
 * @version 1.0
 */
@Configuration
public class MlbHttpClientConfig {
    /**
     * 各Serviceが共有する接続タイムアウト10秒のHTTPクライアントを返します。
     *
     * @return Springがシングルトンとして管理するHTTPクライアント
     */
    @Bean
    public HttpClient mlbHttpClient() {
        // 既存と同じ接続タイムアウトでHTTPクライアントを作成します。
        return HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }
}
