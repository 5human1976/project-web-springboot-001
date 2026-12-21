package uechi.comparisons.hitting;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static uechi.rankings.hitting.MlbHittingSeasonData.GameType.R;

import java.io.ByteArrayOutputStream;
import java.net.http.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.zip.GZIPOutputStream;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import tools.jackson.databind.json.JsonMapper;
import uechi.MlbApiThrottle;
import uechi.comparisons.hitting.MlbHittingHistoryService.Deadline;
import uechi.rankings.hitting.*;

/**
 * 【ソースファイル名】
 * MlbHittingComparisonIntegrationTests.java
 *
 * 【概要】
 * 年度成績と履歴の通信抑止、共有期限、展開容量の境界を外部通信なしで検証します。
 *
 * 【作成日】2026-12-22
 * 【最終更新日】2026-12-22
 *
 * @author masa
 * @version 1.0
 */
class MlbHittingComparisonIntegrationTests {
    @Test
    void decodedLimit() throws Exception {
        // 小さなバッファを繰り返し圧縮し、展開後の上限とその前後を検証します。
        int limit = 16 * 1024 * 1024;
        for (int size : List.of(limit - 1, limit, limit + 1)) {
            var output = new ByteArrayOutputStream();
            try (var gzip = new GZIPOutputStream(output)) {
                byte[] block = new byte[8192];
                for (int left = size; left > 0; left -= block.length) {
                    gzip.write(block, 0, Math.min(left, block.length));
                }
            }
            byte[] compressed = output.toByteArray();
            assertTrue(compressed.length < MlbHittingHistoryService.WIRE_LIMIT);
            var deadline = Deadline.after(Duration.ofSeconds(10));
            if (size <= limit) {
                assertEquals(size, MlbHittingHistoryService.decode(compressed, List.of("gzip"), deadline).length);
            } else {
                assertThrows(IllegalStateException.class,
                        () -> MlbHittingHistoryService.decode(compressed, List.of("gzip"), deadline));
            }
        }
    }

    @Test
    void sharedThrottleAndDeadline() {
        // 通信だけを差し替え、両サービスに同じ抑止管理を注入します。
        var client = mock(HttpClient.class);
        var clock = mock(Clock.class);
        when(clock.instant()).thenReturn(Instant.EPOCH);
        var throttle = new MlbApiThrottle(clock);
        var headers = HttpHeaders.of(Map.of("Retry-After", List.of("17")), (k, v) -> true);
        var info = mock(HttpResponse.ResponseInfo.class);
        when(info.statusCode()).thenReturn(429);
        when(info.headers()).thenReturn(headers);
        try (var context = new AnnotationConfigApplicationContext()) {
            context.registerBean(HttpClient.class, () -> client);
            context.registerBean(JsonMapper.class, () -> JsonMapper.builder().build());
            context.registerBean(MlbApiThrottle.class, () -> throttle);
            context.register(MlbHittingRankingApiService.class, MlbHittingRankingService.class,
                    MlbHittingRankingCache.class, MlbHittingHistoryService.class);
            context.refresh();
            var history = context.getBean(MlbHittingHistoryService.class);
            var rankings = context.getBean(MlbHittingRankingService.class);
            // 期限切れは送信前に拒否し、履歴の429で年度側も停止します。
            assertThrows(IllegalStateException.class,
                    () -> rankings.loadForComparison(2025, R, true, System.nanoTime() - 1));
            verifyNoInteractions(client);
            var response = mock(HttpResponse.class);
            when(response.statusCode()).thenReturn(429);
            when(response.headers()).thenReturn(headers);
            when(client.sendAsync(any(), any())).thenAnswer(call -> {
                HttpResponse.BodyHandler<?> handler = call.getArgument(1);
                handler.apply(info);
                return CompletableFuture.completedFuture(response);
            });
            assertThrows(IllegalStateException.class,
                    () -> history.fetch(7, R, Deadline.after(Duration.ofSeconds(5))));
            assertTrue(throttle.limited());
            when(clock.instant()).thenReturn(Instant.EPOCH.plusSeconds(16));
            assertNull(rankings.load(2025, R, false, true).data());
            verify(client).sendAsync(any(), any());
            // 再開時刻に別年度の429を受け、履歴側の追加通信も抑止します。
            when(clock.instant()).thenReturn(Instant.EPOCH.plusSeconds(17));
            assertFalse(throttle.limited());
            assertNull(rankings.load(2024, R, false, true).data());
            assertTrue(throttle.limited());
            assertThrows(IllegalStateException.class,
                    () -> history.fetch(8, R, Deadline.after(Duration.ofSeconds(5))));
            verify(client, times(2)).sendAsync(any(), any());
        }
    }
}
