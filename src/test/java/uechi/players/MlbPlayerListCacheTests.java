package uechi.players;

import static org.junit.jupiter.api.Assertions.*;
import static uechi.players.MlbPlayerListCache.State.*;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import uechi.players.MlbPlayerListCache.LoadResult;

/**
 * 【ソースファイル名】
 * MlbPlayerListCacheTests.java
 *
 * 【概要】
 * 固定時計と同期制御を使い、年度別キャッシュの境界・障害復旧・排他動作を確認します。
 *
 * 【作成日】2026-12-16
 * 【最終更新日】2026-12-16
 *
 * @author masa
 * @version 1.0
 */
@Timeout(10)
class MlbPlayerListCacheTests {
    private final TestClock clock = new TestClock();
    private final MlbPlayerListCache cache = new MlbPlayerListCache(clock);

    /** テストから経過時間を指定できる日本時間の時計です。 */
    private static final class TestClock extends Clock {
        Instant now = Instant.parse("2026-02-01T00:00:00Z");

        @Override
        public Instant instant() {
            // テストで指定した時刻を参照します。
            return now;
        }

        @Override
        public ZoneId getZone() {
            // 年越しを日本時間に統一します。
            return ZoneId.of("Asia/Tokyo");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            // キャッシュの判定に使用するゾーンを確認します。
            assertEquals(getZone(), zone);
            return this;
        }
    }

    private MlbPlayerSeasonData data(int year, boolean complete) {
        // 正常データと部分データに同一の時刻基準を適用します。
        return new MlbPlayerSeasonData(year, clock.now, List.of(), complete ? List.of() : List.of("一部欠損"),
                complete, cache.currentYear(), new MlbPlayerSeasonData.Options(List.of(), List.of(), List.of(), Map.of()));
    }

    private LoadResult load(int year) {
        // 未取得年度の正常取得を再現します。
        return cache.get(year, false, () -> data(year, true));
    }

    @ParameterizedTest
    @ValueSource(ints = {2025, 2026})
    void expiresAtBoundaryWithoutSlidingOnRead(int year) {
        // 期限直前まで再利用し、境界で再取得しても旧データを先に削除しないことを確認します。
        assertEquals(UNAVAILABLE, cache.peek(year).state());
        var original = load(year).data();
        clock.now = clock.now.plusSeconds(year == 2026 ? 1799 : 86399);
        assertSame(original, load(year).data());
        clock.now = clock.now.plusSeconds(1);
        assertEquals(STALE, cache.peek(year).state());
        assertSame(original, cache.peek(year).data());
        assertNotSame(original, load(year).data());
        assertEquals(FRESH, cache.peek(year).state());
    }

    @Test
    void usesAccessOrderAndThreeEntries() {
        // 先頭年度を再参照してから4年度目を追加し、最も古いアクセスを除外します。
        load(2000);
        load(2001);
        load(2002);
        cache.peek(2000);
        load(2003);
        assertEquals(UNAVAILABLE, cache.peek(2001).state());
        assertEquals(FRESH, cache.peek(2000).state());
        assertThrows(IllegalArgumentException.class, () -> load(1999));
        assertThrows(IllegalArgumentException.class, () -> load(2027));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void preservesSuccessAndRetriesAfterOneMinute(boolean required) {
        // 必須・補助の両障害で正常データと取得日時が維持されることを確認します。
        var original = load(2026).data();
        clock.now = clock.now.plusSeconds(1800);
        var failed = cache.get(2026, false, () -> {
            if (required) throw new IllegalStateException();
            return data(2026, false);
        });
        assertSame(original, failed.data());
        assertEquals(STALE, failed.state());
        assertFalse(failed.warnings().isEmpty());
        clock.now = clock.now.plusSeconds(59);
        assertSame(original, cache.get(2026, false, () -> fail("自動更新が早すぎます")).data());
        clock.now = clock.now.plusSeconds(1);
        assertNotSame(original, load(2026).data());
    }

    @Test
    void expiresPartialAndAllowsManualRefreshAfterFailure() {
        // 旧正常データがない場合だけ部分データを使い、通常の抑止は手動で解除します。
        assertEquals(PARTIAL, cache.get(2025, false, () -> data(2025, false)).state());
        clock.now = clock.now.plusSeconds(59);
        assertEquals(PARTIAL, load(2025).state());
        clock.now = clock.now.plusSeconds(1);
        assertEquals(UNAVAILABLE, cache.peek(2025).state());
        assertEquals(UNAVAILABLE, cache.get(2025, false, () -> { throw new IllegalStateException(); }).state());
        assertEquals(UNAVAILABLE, load(2025).state());
        assertEquals(FRESH, cache.get(2025, true, () -> data(2025, true)).state());
    }

    @Test
    void capsConcurrentYearsAndAllowsRetryAfterRelease() throws Exception {
        // 3年度の取得中に4年度目のAPI通信を開始しないことを検証します。
        var started = new CountDownLatch(3);
        var release = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(3)) {
            for (int year : List.of(2022, 2023, 2024)) {
                pool.submit(() -> cache.get(year, false, () -> {
                    started.countDown();
                    try {
                        release.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(ex);
                    }
                    return data(year, true);
                }));
            }
            try {
                assertTrue(started.await(3, TimeUnit.SECONDS));
                assertEquals(UNAVAILABLE, cache.get(2025, true, () -> fail("同時取得上限超過")).state());
            } finally {
                release.countDown();
            }
        }
        assertEquals(FRESH, load(2025).state());
    }

    @Test
    void invalidatesLogoReferenceAtJapaneseNewYear() {
        // 年が変わると有効期限内であっても現行球団の比較をやり直します。
        clock.now = Instant.parse("2026-12-31T14:59:59Z");
        load(2026);
        clock.now = clock.now.plusSeconds(1);
        assertEquals(STALE, cache.peek(2026).state());
        assertEquals(2027, load(2026).data().logoReferenceYear());
    }

    @ParameterizedTest
    @ValueSource(strings = {"success", "failure", "invalidTeam"})
    void sharesManualLoadAndReleasesWaiters(String outcome) throws Exception {
        // 所有者を停止し、同年度は待機、別年度は進行する状態を作成します。
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var calls = new AtomicInteger();
        Supplier<MlbPlayerSeasonData> loader = () -> {
            calls.incrementAndGet();
            started.countDown();
            try {
                assertTrue(release.await(5, TimeUnit.SECONDS));
            } catch (InterruptedException ex) {
                throw new IllegalStateException(ex);
            }
            if ("invalidTeam".equals(outcome) && calls.get() == 1) throw new MlbPlayerListCache.InvalidTeam();
            if ("failure".equals(outcome)) throw new IllegalStateException();
            return data(2025, true);
        };
        try (var executor = Executors.newSingleThreadExecutor()) {
            var first = executor.submit(() -> cache.get(2025, true, loader));
            assertTrue(started.await(3, TimeUnit.SECONDS));
            var waiter = new java.util.concurrent.FutureTask<>(() -> cache.get(2025, true, loader));
            Thread thread = Thread.ofPlatform().start(waiter);
            try {
                // 待機側の合流後に別年度の取得とロック解放を確認します。
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                while (thread.getState() != Thread.State.WAITING && System.nanoTime() < deadline) {
                    Thread.yield();
                }
                assertEquals(Thread.State.WAITING, thread.getState());
                assertEquals(FRESH, load(2024).state());
            } finally {
                release.countDown();
            }
            // 不正球団の要求だけが失敗し、待機者は自身の取得で正常に完了することを確認します。
            if ("invalidTeam".equals(outcome)) {
                var error = assertThrows(java.util.concurrent.ExecutionException.class, first::get);
                assertInstanceOf(MlbPlayerListCache.InvalidTeam.class, error.getCause());
                assertEquals(FRESH, waiter.get(3, TimeUnit.SECONDS).state());
                assertEquals(2, calls.get());
            } else {
                assertSame(first.get(), waiter.get(3, TimeUnit.SECONDS));
                assertEquals(1, calls.get());
                assertEquals("failure".equals(outcome) ? UNAVAILABLE : FRESH, first.get().state());
            }
            assertEquals(FRESH, cache.get(2025, true, () -> data(2025, true)).state());
        }
    }
}
