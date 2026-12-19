package uechi.rankings.pitching;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.Year;
import java.time.ZoneId;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

import org.springframework.stereotype.Component;

import uechi.rankings.pitching.MlbPitchingRankingApiService.Deadline;
import uechi.rankings.pitching.MlbPitchingSeasonData.GameType;
import uechi.rankings.pitching.MlbPitchingSeasonData.Key;

/**
 * 【ソースファイル名】
 * MlbPitchingRankingCache.java
 *
 * 【概要】
 * 年度単位のLRUと試合区分別の取得予約を管理し、異なる世代の規定情報の混入を防止します。
 *
 * 【作成日】2026-12-18
 * 【最終更新日】2026-12-18
 *
 * @author masa
 * @version 1.0
 */
@Component
public class MlbPitchingRankingCache {
    public enum State { FRESH, PARTIAL, STALE, UNAVAILABLE }

    /** qualifiedIdsのnullは未判定を表し、正常な該当者ゼロと区別します。 */
    public record Result(State state, MlbPitchingSeasonData data, Set<Long> qualifiedIds, String notice) {
        public Result {
            // 判定済みの選手集合を外部から変更できないようにします。
            qualifiedIds = qualifiedIds == null ? null : Set.copyOf(qualifiedIds);
        }
    }

    private record Entry(MlbPitchingSeasonData data, Set<Long> qualified) {}
    private record Request(Key key, boolean qualified) {}

    private static final class Flight {
        final CompletableFuture<Result> result = new CompletableFuture<>();
        final Deadline deadline;
        final MlbPitchingSeasonData generation;
        Thread worker;

        Flight(Deadline deadline, MlbPitchingSeasonData generation) {
            // 取得開始時のスナップショットを世代識別に使用します。
            this.deadline = deadline;
            this.generation = generation;
        }
    }

    private final Clock clock;
    private final Map<Integer, EnumMap<GameType, Entry>> years = new LinkedHashMap<>(4, 0.75f, true);
    private final Map<Request, Flight> pending = new HashMap<>();
    private final Map<Request, Instant> failures = new HashMap<>();

    public MlbPitchingRankingCache() {
        // 現在年度と有効期限を同じ時計で管理します。
        this(Clock.systemUTC());
    }

    MlbPitchingRankingCache(Clock clock) {
        // 年度の境界を日本時間で判定します。
        this.clock = clock.withZone(ZoneId.of("Asia/Tokyo"));
    }

    int currentYear() {
        // キャッシュの有効期間とロゴの参照年を判定します。
        return Year.now(clock).getValue();
    }

    Instant now() {
        // 取得完了と失敗の記録に同じ時刻源を使用します。
        return clock.instant();
    }

    private Entry entry(Key key) {
        // アクセス順の変更も含め、呼出元でロックを保持します。
        var year = years.get(key.season());
        return year == null ? null : year.get(key.gameType());
    }

    private State state(Entry entry) {
        // 補助情報が欠けた場合だけ短い期間で再取得します。
        if (entry == null) {
            return State.UNAVAILABLE;
        }
        var data = entry.data();
        boolean partial = !data.warnings().isEmpty();
        Duration ttl = partial ? Duration.ofMinutes(1)
                : data.key().season() == currentYear() ? Duration.ofMinutes(30) : Duration.ofHours(24);
        if (data.logoReferenceYear() != currentYear() || !now().isBefore(data.fetchedAt().plus(ttl))) {
            return State.STALE;
        }
        return partial ? State.PARTIAL : State.FRESH;
    }

    private Result fallback(Request request, String notice) {
        // 取得失敗を空集合に変換せず、同じキーの前回結果だけを提示します。
        Entry old = entry(request.key());
        if (old == null) {
            return new Result(State.UNAVAILABLE, null, null, notice);
        }
        State status = request.qualified() ? state(old)
                : old.data().warnings().isEmpty() ? State.STALE : State.PARTIAL;
        var data = old.data();
        if (data.logoReferenceYear() != currentYear()) {
            data = data.withoutLogos();
        }
        return new Result(status, data, old.qualified(), notice);
    }

    private boolean busy(int year) {
        // R・Pと規定判定のいずれかが取得中なら年度全体を保護します。
        return pending.keySet().stream().anyMatch(r -> r.key().season() == year);
    }

    synchronized Result peek(Key key) {
        // 世代の切替時は取得を開始せず、既に公開された結果だけを参照します。
        Entry current = entry(key);
        State status = state(current);
        if (status == State.UNAVAILABLE || status == State.STALE) {
            return fallback(new Request(key, false), "成績を再確認してください。");
        }
        return new Result(status, current.data(), current.qualified(), null);
    }

    Result get(Key key, boolean manual, Deadline deadline, Supplier<MlbPitchingSeasonData> loader) {
        // 新しい世代の規定投球回集合は未取得として登録します。
        return obtain(new Request(key, false), null, manual, deadline, () -> new Entry(loader.get(), null));
    }

    Result qualified(MlbPitchingSeasonData base, Deadline deadline, Supplier<Set<Long>> loader) {
        // 成績本体は保持し、同じ世代にだけ判定集合を追加します。
        return obtain(new Request(base.key(), true), base, false, deadline, () -> new Entry(base, Set.copyOf(loader.get())));
    }

    private Result obtain(Request request, MlbPitchingSeasonData base, boolean manual,
            Deadline deadline, Supplier<Entry> loader) {
        Flight task;
        boolean ownerRequest;
        synchronized (this) {
            // 同一キーでは成績更新と規定判定を区別し、規定は同じ世代に限り再利用します。
            Entry old = entry(request.key());
            State status = state(old);
            if (request.qualified() && (old == null || old.data() != base)) {
                return new Result(State.UNAVAILABLE, null, null, "成績が更新されました。");
            }
            task = pending.get(request);
            ownerRequest = task == null;
            if (task == null) {
                failures.values().removeIf(until -> !now().isBefore(until));
                if (!manual && failures.containsKey(request)) {
                    return fallback(request, "再取得を一時抑止しています。");
                }
                if (request.qualified() ? old.qualified() != null
                        : !manual && (status == State.FRESH || status == State.PARTIAL)) {
                    return new Result(status, old.data(), old.qualified(), null);
                }
                // 最大3年度の取得枠を予約し、通信は仮想スレッドで同期区間から分離します。
                if (!busy(request.key().season())
                        && pending.keySet().stream().map(r -> r.key().season()).distinct().count() >= 3) {
                    return fallback(request, "取得中の年度数が上限に達しました。");
                }
                Flight owner = new Flight(deadline, base);
                task = owner;
                pending.put(request, owner);
                owner.worker = Thread.startVirtualThread(() -> run(request, owner, loader));
            }
        }
        // 参加者の待機時間が切れても、取得元の処理を維持します。
        try {
            var result = task.result.get(deadline.remaining(), TimeUnit.NANOSECONDS);
            deadline.remaining();
            return result;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (TimeoutException | ExecutionException | IllegalStateException ex) {
            // 以下で期限超過した予約だけを失効します。
        }
        synchronized (this) {
            if (ownerRequest && pending.remove(request, task)) {
                task.worker.interrupt();
                failures.put(request, now().plusSeconds(60));
                task.result.complete(fallback(request, "取得を中断しました。"));
            }
            return fallback(request, "取得の待機を終了しました。");
        }
    }

    private void run(Request request, Flight task, Supplier<Entry> loader) {
        // ロック外で通信と解析を完了し、期限内であることを公開直前にも確認します。
        try {
            task.deadline.remaining();
            Entry loaded = loader.get();
            synchronized (this) {
                if (pending.get(request) != task) {
                    return;
                }
                task.deadline.remaining();
                var key = request.key();
                Entry old = entry(key);
                if (!loaded.data().key().equals(key) || loaded.data().logoReferenceYear() != currentYear()
                        || (request.qualified() && (old == null || old.data() != task.generation))
                        || (old != null && old.data().warnings().isEmpty() && !loaded.data().warnings().isEmpty())) {
                    throw new IllegalStateException("旧正常値を維持します。");
                }
                // 正常取得時だけ追放を行い、片方の区分の更新ではもう一方を維持します。
                task.deadline.remaining();
                if (!years.containsKey(key.season()) && years.size() >= 3) {
                    int victim = years.keySet().stream().filter(y -> !busy(y)).findFirst().orElseThrow();
                    years.remove(victim);
                    failures.keySet().removeIf(r -> r.key().season() == victim);
                }
                years.computeIfAbsent(key.season(), y -> new EnumMap<>(GameType.class)).put(key.gameType(), loaded);
                failures.remove(request);
                if (!request.qualified()) {
                    // 旧世代の規定取得を無効化し、新世代への混入を防止します。
                    var qualification = new Request(key, true);
                    failures.remove(qualification);
                    Flight obsolete = pending.remove(qualification);
                    if (obsolete != null) {
                        obsolete.worker.interrupt();
                        obsolete.result.complete(new Result(State.UNAVAILABLE, null, null, "成績が更新されました。"));
                    }
                }
                pending.remove(request);
                task.result.complete(new Result(state(loaded), loaded.data(), loaded.qualified(), null));
            }
        } catch (RuntimeException ex) {
            // JSON本文などの外部入力を含めず、障害の種類だけを記録します。
            org.slf4j.LoggerFactory.getLogger(getClass()).warn("投手成績の取得失敗 {} {}", request, ex.getClass().getSimpleName());
        } finally {
            // 例外時も予約と参加者を解放し、連続した自動取得を抑止します。
            synchronized (this) {
                if (pending.remove(request, task)) {
                    failures.put(request, now().plusSeconds(60));
                    task.result.complete(fallback(request, request.qualified()
                            ? "規定投球回情報を取得できません。" : "投手成績を更新できません。"));
                }
            }
        }
    }
}
