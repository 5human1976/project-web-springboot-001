package uechi.rankings.pitching;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static uechi.rankings.pitching.MlbPitchingSeasonData.GameType.*;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import uechi.rankings.pitching.MlbPitchingRankingApiService.Deadline;
import uechi.rankings.pitching.MlbPitchingRankingCache.State;
import uechi.rankings.pitching.MlbPitchingSeasonData.Key;

/**
 * 【ソースファイル名】
 * MlbPitchingRankingCacheTests.java
 *
 * 【概要】
 * 年度単位の追放、期限、同時取得と規定判定の世代を検証します。
 *
 * 【作成日】2026-12-18
 * 【最終更新日】2026-12-18
 *
 * @author masa
 * @version 1.0
 */
@Timeout(10)
class MlbPitchingRankingCacheTests {
    private static final Key KEY = new Key(2025, R);
    private final Clock clock = mock(Clock.class);
    private final MlbPitchingRankingCache cache;
    private Instant now = Instant.parse("2026-03-01T00:00:00Z");

    MlbPitchingRankingCacheTests() {
        // TTL境界だけを進め、通信待機の単調時計とは独立に検証します。
        when(clock.withZone(any())).thenReturn(clock);
        when(clock.getZone()).thenReturn(ZoneId.of("Asia/Tokyo"));
        when(clock.instant()).thenAnswer(i -> now);
        cache = new MlbPitchingRankingCache(clock);
    }

    private Deadline deadline() {
        // 通常の取得テストに共通の待機期限を設定します。
        return Deadline.after(Duration.ofSeconds(5));
    }

    private MlbPitchingSeasonData data(Key key, String... warnings) {
        // 同じ時刻に更新しても世代が変わるように別インスタンスを作成します。
        return new MlbPitchingSeasonData(key, now, 2026, List.of(), Map.of(), List.of(warnings));
    }

    private MlbPitchingSeasonData load(Key key) {
        // 指定年度と試合区分の正常データを取得します。
        return cache.get(key, false, deadline(), () -> data(key)).data();
    }

    @Test
    void evictsBothTypesOfLeastRecentlyUsedYear() {
        // 3年度を埋めてからRを参照し、同年度のPも保護されることを確認します。
        var old = new Key(2023, P);
        var kept = load(old);
        var gone = load(KEY);
        var post = load(new Key(2025, P));
        load(new Key(2024, R));
        var fourth = load(new Key(2024, P));
        load(new Key(2023, R));
        assertSame(gone, cache.peek(KEY).data());
        assertSame(fourth, cache.peek(new Key(2024, P)).data());
        assertSame(kept, cache.peek(old).data());
        load(new Key(2026, R));
        assertNull(cache.peek(KEY).data());
        assertNull(cache.peek(new Key(2025, P)).data());
        assertSame(kept, load(old));
        assertNotSame(gone, load(KEY));
        assertNotSame(post, load(new Key(2025, P)));
    }

    @Test
    void expiresEachDatasetAtItsOwnBoundary() {
        // 現年度30分、過年度24時間、部分取得1分の境界を照合します。
        Key current = new Key(2026, R);
        Key partial = new Key(2026, P);
        var past = load(KEY);
        var present = load(current);
        var missing = cache.get(partial, false, deadline(), () -> data(partial, "不足")).data();
        now = now.plusSeconds(59);
        assertSame(missing, load(partial));
        now = now.plusSeconds(1);
        assertNotSame(missing, load(partial));
        now = now.plusSeconds(1739);
        assertSame(present, load(current));
        now = now.plusSeconds(1);
        assertNotSame(present, load(current));
        assertSame(past, load(KEY));
        now = now.plusSeconds(84600);
        assertNotSame(past, load(KEY));
    }

    @Test
    void preservesOldCompleteAndSuppressesRepeatedFailure() {
        // 手動更新の部分取得で正常値を上書きせず、失敗直後の再取得を防止します。
        var old = load(KEY);
        var result = cache.get(KEY, true, deadline(), () -> data(KEY, "部分"));
        assertEquals(State.STALE, result.state());
        assertSame(old, result.data());
        assertEquals(State.STALE, cache.get(KEY, false, deadline(), () -> data(KEY)).state());
        var other = new Key(2025, P);
        assertNull(cache.get(other, true, deadline(), () -> { throw new IllegalStateException(); }).data());
        assertNull(load(other));
        now = now.plusSeconds(60);
        assertNotNull(load(other));
    }

    @Test
    void sharesOneLoadAndLimitsOnlyTheWaitingCaller() throws Exception {
        // 取得中も別区分を読み込めることと、待機者だけが期限切れになることを確認します。
        var start = new CountDownLatch(1);
        var release = new CompletableFuture<MlbPitchingSeasonData>();
        var calls = new AtomicInteger();
        var first = CompletableFuture.supplyAsync(() -> cache.get(KEY, false, deadline(), () -> {
            calls.incrementAndGet();
            start.countDown();
            return release.join();
        }));
        assertTrue(start.await(3, TimeUnit.SECONDS));
        assertNotNull(load(new Key(2025, P)));
        assertNull(cache.get(KEY, false, Deadline.after(Duration.ofMillis(80)), () -> {
            calls.incrementAndGet();
            return data(KEY);
        }).data());
        release.complete(data(KEY));
        assertSame(first.get().data(), load(KEY));
        assertEquals(1, calls.get());
    }

    @Test
    void discardsExpiredWorkEvenIfItIgnoresCancellation() throws Exception {
        // 割込みを無視する解析を再現し、期限後の完了で新しい正常値が消えないことを確認します。
        var start = new CountDownLatch(1);
        var finish = new CompletableFuture<MlbPitchingSeasonData>();
        var worker = new CompletableFuture<Thread>();
        var future = CompletableFuture.supplyAsync(() -> cache.get(KEY, false,
                Deadline.after(Duration.ofMillis(300)), () -> {
                    worker.complete(Thread.currentThread());
                    start.countDown();
                    return finish.join();
                }));
        assertTrue(start.await(2, TimeUnit.SECONDS));
        assertNull(future.get().data());
        var fresh = cache.get(KEY, true, deadline(), () -> data(KEY)).data();
        finish.complete(data(KEY));
        worker.get().join();
        assertNotNull(fresh);
        assertSame(fresh, load(KEY));
    }

    @Test
    void suppressesPreviousYearsLogoOnFailedNewYearRefresh() {
        // 年が変わって照合できない場合、球団マスターと選手所属の両方でロゴを抑止します。
        var team = new MlbPitchingTeamMembership(119, "Team", "T", 104, 203, true);
        var item = new MlbPitchingRankingItem(1, "Name", null, 31, "P", "L", "R", "Japan", List.of(team), true, null);
        cache.get(KEY, false, deadline(), () -> new MlbPitchingSeasonData(KEY, now, 2026,
                List.of(item), Map.of(119L, team), List.of()));
        now = Instant.parse("2027-01-01T00:00:00Z");
        var result = cache.get(KEY, false, deadline(), () -> { throw new IllegalStateException(); });
        assertEquals(State.STALE, result.state());
        assertFalse(result.data().teams().get(119L).logoAllowed());
        assertFalse(result.data().items().getFirst().teams().getFirst().logoAllowed());
    }

    @Test
    void evictionProtectsAnUpdatingYear() throws Exception {
        // 古い年度を更新している途中に4年度目が届いても、処理中の年度を保護します。
        var post = new Key(2025, P);
        var previous = load(post);
        load(KEY);
        var started = new CountDownLatch(1);
        var release = new CompletableFuture<MlbPitchingSeasonData>();
        var update = CompletableFuture.supplyAsync(() -> cache.get(KEY, true, deadline(), () -> {
            started.countDown();
            return release.join();
        }));
        assertTrue(started.await(2, TimeUnit.SECONDS));
        load(new Key(2024, R));
        load(new Key(2023, R));
        load(new Key(2026, R));
        assertSame(previous, load(post));
        release.complete(data(KEY));
        assertSame(update.get().data(), load(KEY));
    }

    @Test
    void lateQualificationCannotAttachToNewGeneration() throws Exception {
        // 規定判定の途中で成績を更新し、遅延したID集合を破棄します。
        var old = load(KEY);
        var start = new CountDownLatch(1);
        var delayed = new CompletableFuture<Set<Long>>();
        var qualification = CompletableFuture.supplyAsync(() -> cache.qualified(old, deadline(), () -> {
            start.countDown();
            return delayed.join();
        }));
        assertTrue(start.await(2, TimeUnit.SECONDS));
        var fresh = cache.get(KEY, true, deadline(), () -> data(KEY)).data();
        delayed.complete(Set.of(1L));
        assertNull(qualification.get().qualifiedIds());
        assertEquals(Set.of(2L), cache.qualified(fresh, deadline(), () -> Set.of(2L)).qualifiedIds());
    }
}
