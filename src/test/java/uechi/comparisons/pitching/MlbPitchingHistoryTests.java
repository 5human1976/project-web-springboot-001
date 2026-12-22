package uechi.comparisons.pitching;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static uechi.rankings.pitching.MlbPitchingSeasonData.GameType.R;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import uechi.rankings.pitching.MlbPitchingRankingCache.State;
import uechi.comparisons.pitching.MlbPitchingComparisonService.Deadline;
import uechi.comparisons.pitching.MlbPitchingHistoryCache.*;

/**
 * 【ソースファイル名】
 * MlbPitchingHistoryTests.java
 *
 * 【概要】
 * 投手履歴の選択とキャッシュの境界、共有取得中の失敗・追放を検証します。
 *
 * 【作成日】2026-12-22
 * 【最終更新日】2026-12-22
 *
 * @author masa
 * @version 1.0
 */
class MlbPitchingHistoryTests {
    private final Clock clock = mock(Clock.class);
    private final MlbPitchingHistoryCache cache = new MlbPitchingHistoryCache(clock);
    private final Key key = new Key(1,R);
    private final History normal = new History(Map.of(), Set.of(), Instant.EPOCH, List.of());
    private final History partial = new History(Map.of(), Set.of(2022), Instant.EPOCH, List.of());

    MlbPitchingHistoryTests() {
        // TTLの起点を固定します。
        time(0);
    }

    private void time(int seconds) {
        // 実際に待機せずキャッシュの時刻だけを進めます。
        when(clock.instant()).thenReturn(Instant.EPOCH.plusSeconds(seconds));
    }

    private History parse(String rows) {
        // 調査資料を参照せず年度履歴を再現します。
        var root = JsonMapper.builder().build().readTree("""
                {"stats":[{"group":{"displayName":"pitching"},"type":{"displayName":"yearByYear"},"splits":[%s]}]}
                """.formatted(rows));
        return new MlbPitchingHistoryService(null,cache,clock).parse(root,key,2026,Deadline.start());
    }

    @Test
    void transferAndInvalidRows() {
        // 合算行を一度だけ採用し、未登板、合算不能、別選手の混入を区別します。
        String row = """
                {"season":"2022","player":{"id":1},"sport":{"id":1},"gameType":"R",%s,"stat":{"outs":%d,"earnedRuns":29}}
                """;
        String a = row.formatted("\"team\":{\"id\":158}",102);
        String b = row.formatted("\"team\":{\"id\":135}",48);
        String total = row.formatted("\"numTeams\":2",150);
        var result = parse(String.join(",",a,b,total));
        assertEquals(150,result.seasons().get(2022).outs());
        assertEquals("5.22",uechi.rankings.pitching.MlbPitchingMetric.ERA.format(result.seasons().get(2022)));
        assertTrue(parse("").seasons().isEmpty());
        assertTrue(parse(a.replace("2022","1999")).seasons().isEmpty());
        for (String invalid : List.of(a+","+b,total+","+total,a.replace("\"team\"", "\"numTeams\":2,\"team\""))) {
            assertEquals(Set.of(2022),parse(invalid).invalidYears());
        }
        for (String wrong : List.of(a.replace("2022","2027"), a.replace("\"R\"","\"P\""),
                a.replace("\"player\":{\"id\":1}", "\"player\":{\"id\":2}"))) {
            assertThrows(IllegalStateException.class, () -> parse(wrong));
        }
    }

    @Test
    void ttlAndStaleFallback() {
        // 正常、期限到達、旧正常優先、失敗抑止、再取得を順に確認します。
        var d = Deadline.start();
        cache.load(key,d,()->normal);
        time(1799);
        assertSame(normal,cache.load(key,d,()->fail()).data());
        time(1800);
        assertEquals(State.STALE,cache.load(key,d,()->partial).quality().state());
        time(1859);
        assertSame(normal,cache.load(key,d,()->fail()).data());
        time(1860);
        assertEquals(State.STALE,cache.load(key,d,()->{throw new IllegalStateException();}).quality().state());
        time(1920);
        assertEquals(State.FRESH,cache.load(key,d,()->normal).quality().state());
        var other = new Key(2,R);
        assertEquals(State.PARTIAL,cache.load(other,d,()->partial).quality().state());
        time(1979);
        assertSame(partial,cache.load(other,d,()->fail()).data());
        time(1980);
        assertSame(normal,cache.load(other,d,()->normal).data());
    }

    @Test
    void accessOrderAndCapacity() {
        // 64件目までを保持し、利用直後の先頭キーを追放対象から外します。
        var d = Deadline.start();
        for (int i=1;i<=64;i++) {
            cache.load(new Key(i,R),d,()->normal);
        }
        cache.load(key,d,()->fail());
        cache.load(new Key(65,R),d,()->normal);
        cache.load(key,d,()->fail());
        assertSame(partial,cache.load(new Key(2,R),d,()->partial).data());
    }

    @Test
    void allEntriesBusy() throws Exception {
        // 全件を更新中に65件目を取得し、上限超過や予約中の旧値追放を防ぎます。
        var d = Deadline.start();
        var entered = new CountDownLatch(64);
        var release = new CountDownLatch(1);
        for (int i=1;i<=64;i++) {
            cache.load(new Key(i,R),d,()->normal);
        }
        time(1800);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<HistoryResult>> tasks = new ArrayList<>();
            for (int i=1;i<=64;i++) {
                var k = new Key(i,R);
                tasks.add(pool.submit(() -> cache.load(k,d,()->{
                    entered.countDown();
                    await(release);
                    return partial;
                })));
            }
            try {
                assertTrue(entered.await(5,TimeUnit.SECONDS));
                cache.load(new Key(65,R),d,()->normal);
            } finally {
                release.countDown();
            }
            for (var task : tasks) {
                assertSame(normal,task.get().data());
            }
            assertSame(partial,cache.load(new Key(65,R),d,()->partial).data());
        }
    }

    private static void await(CountDownLatch latch) {
        // 取得処理の進行をテスト側から制御します。
        try {
            assertTrue(latch.await(10,TimeUnit.SECONDS));
        } catch (InterruptedException ex) {
            throw new AssertionError(ex);
        }
    }

    @Test
    void waiterTimeoutDoesNotCancelOwner() throws Exception {
        // 短い期限の参加者だけを失敗させ、他の参加者には同じ結果を返します。
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var calls = new AtomicInteger();
        Supplier<History> fetch = () -> {
            calls.incrementAndGet();
            entered.countDown();
            await(release);
            return normal;
        };
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var owner = pool.submit(()->cache.load(key,Deadline.start(),fetch));
            await(entered);
            var waiter = pool.submit(()->cache.load(key,Deadline.start(),fetch));
            try {
                var shortWait = new Deadline(System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(40));
                assertNull(cache.load(key,shortWait,fetch).data());
                assertFalse(owner.isDone());
            } finally {
                release.countDown();
            }
            assertSame(normal,owner.get().data());
            assertSame(normal,waiter.get().data());
            assertEquals(1,calls.get());
        }
    }

    @Test
    void lateOwnerCannotRestoreEvictedEntry() throws Exception {
        // 期限切れの予約を置換した後、65件目の登録で追放された値が復活しないことを確認します。
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var owner = pool.submit(() -> {
                var deadline = new Deadline(System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(100));
                return cache.load(key, deadline, () -> {
                    entered.countDown();
                    await(release);
                    return normal;
                });
            });
            try {
                await(entered);
                Thread.sleep(120);
                assertSame(partial, cache.load(key, Deadline.start(), () -> partial).data());
                for (int i = 2; i <= 65; i++) {
                    cache.load(new Key(i, R), Deadline.start(), () -> normal);
                }
            } finally {
                release.countDown();
            }
            assertNull(owner.get().data());
            var reload = new AtomicInteger();
            cache.load(key, Deadline.start(), () -> {
                reload.incrementAndGet();
                return normal;
            });
            assertEquals(1, reload.get());
        }
    }

    @Test
    void exceptionalCompletionAndExpiredOwner() {
        // 例外終了や取得途中の期限切れで予約や正常値が残らないことを検証します。
        assertThrows(AssertionError.class,()->cache.load(key,Deadline.start(),()->{throw new AssertionError();}));
        var deadline = new Deadline(System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(30));
        assertNull(cache.load(key,deadline,()->{
            while (!deadline.expired()) {
                java.util.concurrent.locks.LockSupport.parkNanos(1_000_000);
            }
            return partial;
        }).data());
        assertSame(normal,cache.load(key,Deadline.start(),()->normal).data());
    }
}
