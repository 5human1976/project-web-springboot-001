package uechi.comparisons.pitching;

import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;
import uechi.rankings.pitching.MlbPitchingSeasonData.GameType;
import uechi.rankings.pitching.MlbPitchingRankingCache.State;
import uechi.rankings.pitching.MlbPitchingStats;
import uechi.comparisons.pitching.MlbPitchingComparisonService.Deadline;
import uechi.comparisons.pitching.MlbPitchingComparisonResult.*;

/**
 * 【ソースファイル名】
 * MlbPitchingHistoryCache.java
 *
 * 【概要】
 * 投手別の年度履歴を試合区分ごとに共有し、取得失敗時は同じキーの旧履歴を優先します。
 *
 * 【作成日】2026-12-22
 * 【最終更新日】2026-12-22
 *
 * @author masa
 * @version 1.0
 */
@Component
class MlbPitchingHistoryCache {
    record Key(long playerId, GameType gameType) {}
    record History(Map<Integer, MlbPitchingStats> seasons, Set<Integer> invalidYears,
            Instant fetchedAt, List<Notice> notices) {
        History {
            // 共有する年別成績を昇順の読み取り専用データとして確定します。
            seasons = Collections.unmodifiableMap(new TreeMap<>(seasons));
            invalidYears = Set.copyOf(invalidYears);
            notices = List.copyOf(notices);
        }

        boolean partial() {
            // 欠落年度の警告付き応答には短い有効期限を適用します。
            return !invalidYears.isEmpty() || !notices.isEmpty();
        }
    }

    record HistoryResult(History data, Quality quality) {
        static HistoryResult of(History data, boolean failed) {
            // 再取得失敗時にも元の取得日時と欠損情報を保持します。
            if (data == null) {
                return new HistoryResult(null, Quality.unavailable());
            }
            var reasons = EnumSet.noneOf(DataReason.class);
            if (failed) {
                reasons.add(DataReason.OLD_CACHE);
                reasons.add(DataReason.UPDATE_FAILED);
            }
            if (data.partial()) {
                reasons.add(DataReason.HISTORY_GAP);
            }
            State state = data.partial() ? State.PARTIAL : failed ? State.STALE : State.FRESH;
            Coverage coverage = data.partial() ? Coverage.INCOMPLETE
                    : data.seasons().isEmpty() ? Coverage.EMPTY : Coverage.COMPLETE;
            return new HistoryResult(data, new Quality(state, coverage, data.fetchedAt(), reasons));
        }
    }

    private record Entry(HistoryResult result, Instant expires) {}
    private record Flight(Deadline deadline, CompletableFuture<HistoryResult> future) {}
    private final Clock clock;
    private final Map<Key, Entry> entries = new LinkedHashMap<>(64, .75f, true);
    private final Map<Key, Flight> pending = new HashMap<>();

    MlbPitchingHistoryCache() {
        // 共通Beanを追加せず、通常運用では標準時計を使用します。
        this(Clock.systemUTC());
    }

    MlbPitchingHistoryCache(Clock clock) {
        // TTLは通信の単調時計と分離して管理します。
        this.clock = clock;
    }

    HistoryResult load(Key key, Deadline d, Supplier<History> fetch) {
        Flight flight;
        boolean owner;
        History old;
        synchronized (this) {
            // 有効値と失敗抑止を先に確認し、同じキーの取得予約を共有します。
            d.remaining();
            Entry entry = entries.get(key);
            if (entry != null && clock.instant().isBefore(entry.expires())) {
                return entry.result();
            }
            old = entry == null ? null : entry.result().data();
            flight = pending.get(key);
            // 所有者の期限を過ぎた予約は置換し、旧処理の遅延完了から新しい履歴を保護します。
            owner = flight == null || flight.deadline().endNanos() - System.nanoTime() <= 0;
            if (owner) {
                flight = new Flight(d, new CompletableFuture<>());
                pending.put(key, flight);
            }
        }
        if (!owner) {
            // 待機側の期限切れや割込みで共有処理を取り消さないようにします。
            try {
                long budget = Math.min(d.remaining(), flight.deadline().remaining());
                var shared = flight.future().get(budget, TimeUnit.NANOSECONDS);
                d.remaining();
                return shared;
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } catch (TimeoutException | ExecutionException | IllegalStateException ex) {
                // この要求だけ旧値に切り替えます。
            }
            return HistoryResult.of(old, true);
        }

        // 全体ロックの外で通信し、正常履歴を部分取得で上書きしないようにします。
        try {
            History fresh;
            try {
                d.remaining();
                fresh = fetch.get();
            } catch (RuntimeException ex) {
                fresh = null;
            }
            boolean failed = fresh == null || (old != null && !old.partial() && fresh.partial());
            HistoryResult result = HistoryResult.of(failed ? old : fresh, failed);
            synchronized (this) {
                // 予約の同一性と期限を再確認し、遅延した結果の登録を防止します。
                Instant expiry = clock.instant().plusSeconds(failed || fresh.partial() ? 60 : 1800);
                if (pending.get(key) != flight || d.expired()) {
                    result = HistoryResult.of(old, true);
                } else if (makeRoom(key)) {
                    entries.put(key, new Entry(result, expiry));
                }
            }
            flight.future().complete(result);
            return result;
        } catch (RuntimeException | Error ex) {
            // 予期しない障害でも参加者の待機を終了します。
            flight.future().completeExceptionally(ex);
            throw ex;
        } finally {
            synchronized (this) {
                pending.remove(key, flight);
            }
        }
    }

    private boolean makeRoom(Key key) {
        // 更新中の履歴を追放対象から外し、全件予約中は今回値を保存せずに返します。
        if (entries.containsKey(key) || entries.size() < 64) {
            return true;
        }
        var keys = entries.keySet().iterator();
        while (keys.hasNext()) {
            if (!pending.containsKey(keys.next())) {
                keys.remove();
                return true;
            }
        }
        return false;
    }
}
