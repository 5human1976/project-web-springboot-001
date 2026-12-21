package uechi.comparisons.hitting;

import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;
import uechi.rankings.hitting.MlbHittingSeasonData.GameType;
import uechi.comparisons.hitting.MlbHittingHistoryService.*;

/**
 * 【ソースファイル名】
 * MlbHittingHistoryCache.java
 *
 * 【概要】
 * 選手と試合区分ごとに履歴を共有し、取得失敗時に旧正常データを優先します。
 *
 * 【作成日】2026-12-21
 * 【最終更新日】2026-12-21
 *
 * @author masa
 * @version 1.0
 */
@org.springframework.stereotype.Component
class MlbHittingHistoryCache {
    record Key(long id, GameType type) {}
    record Entry(History history, Instant expires, History normal) {}
    private final Map<Key, Entry> entries = new LinkedHashMap<>(64, .75f, true);
    private final Map<Key, CompletableFuture<History>> pending = new HashMap<>();
    private final Clock clock;

    MlbHittingHistoryCache() {
        // 通常運用では実時間を使用します。
        this(Clock.systemUTC());
    }

    MlbHittingHistoryCache(Clock clock) {
        // 期限境界を検証できるよう時計を受け取ります。
        this.clock = clock;
    }

    History load(Key key, Deadline deadline, Supplier<History> fetch) {
        // 同じ要求を共有し、待機中や通信中はロックを解放します。
        Entry old;
        var mine = new CompletableFuture<History>();
        CompletableFuture<History> other;
        synchronized (this) {
            deadline.remaining();
            old = entries.get(key);
            if (old != null && clock.instant().isBefore(old.expires())) {
                return old.history();
            }
            other = pending.putIfAbsent(key, mine);
        }
        if (other != null) {
            try {
                return other.get(deadline.remaining(), TimeUnit.NANOSECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (ExecutionException | TimeoutException | IllegalStateException e) {
                // 他の利用者の取得を中断せず、この要求だけ旧履歴を使用します。
            }
            return fallback(old, "履歴の待機を完了できませんでした。");
        }
        try {
            History result;
            try {
                result = fetch.get();
                if (!result.warnings().isEmpty() && usable(old)) {
                    result = fallback(old, "履歴が不完全なため前回の成績を表示します。");
                }
            } catch (RuntimeException e) {
                result = fallback(old, "履歴取得に失敗しました。");
            }
            // 期限切れや追放後の結果を再登録せず、失敗時の再取得を抑止します。
            synchronized (this) {
                if (deadline.end() - System.nanoTime() <= 0 || Thread.currentThread().isInterrupted()) {
                    result = fallback(old, "履歴取得を中断しました。");
                } else if (entries.get(key) == old) {
                    entries.put(key, new Entry(result, clock.instant().plusSeconds(result.warnings().isEmpty() ? 1800 : 60),
                            result.warnings().isEmpty() ? result : old == null ? null : old.normal()));
                    if (entries.size() > 64) {
                        entries.remove(entries.keySet().iterator().next());
                    }
                }
            }
            mine.complete(result);
            return result;
        } finally {
            // 異常終了時も待機者を解放します。
            if (!mine.isDone()) {
                mine.completeExceptionally(new IllegalStateException());
            }
            synchronized (this) {
                pending.remove(key, mine);
            }
        }
    }

    private boolean usable(Entry old) {
        // 正常な空履歴と取得に失敗した空履歴を区別します。
        return old != null && old.normal() != null;
    }

    private History fallback(Entry old, String message) {
        // 以前の取得日時を維持します。
        return old == null ? new History(Map.of(), null, List.of(message))
                : new History(old.history().years(), old.history().fetchedAt(), List.of(message));
    }
}
