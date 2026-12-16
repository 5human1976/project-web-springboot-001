package uechi.players;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.Year;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 【ソースファイル名】
 * MlbPlayerListCache.java
 *
 * 【概要】
 * 年度別の取得処理を共有し、更新失敗時には直近の正常な一覧を優先します。
 *
 * 【作成日】2026-12-15
 * 【最終更新日】2026-12-16
 *
 * @author masa
 * @version 1.0
 */
@Component
public class MlbPlayerListCache {
    private static final Logger LOG = LoggerFactory.getLogger(MlbPlayerListCache.class);
    private static final int LIMIT = 3;
    private final Clock clock;
    private final LinkedHashMap<Integer, MlbPlayerSeasonData> entries = new LinkedHashMap<>(4, 0.75f, true);
    private final Map<Integer, Instant> failures = new HashMap<>();
    private final Map<Integer, CompletableFuture<LoadResult>> pending = new HashMap<>();

    /** 年度取得の成否と利用可能なデータの状態を区別します。 */
    public enum State { FRESH, PARTIAL, STALE, UNAVAILABLE }

    /** 表示時の警告を正常データ本体から分けて保持します。 */
    public record LoadResult(State state, MlbPlayerSeasonData data, List<String> warnings) {
        public LoadResult {
            // 利用側による警告の書き換えを防止します。
            warnings = List.copyOf(warnings);
        }
    }

    public MlbPlayerListCache() {
        // システムの現在時刻を使用します。
        this(Clock.systemUTC());
    }

    MlbPlayerListCache(Clock clock) {
        // 実行環境のタイムゾーンに依存せず日本の年を判定します。
        this.clock = clock.withZone(ZoneId.of("Asia/Tokyo"));
    }

    int currentYear() {
        // 年度の切替をリクエストごとに判定します。
        return Year.now(clock).getValue();
    }

    Instant now() {
        // TTLと取得完了時刻を同じ時計で管理します。
        return clock.instant();
    }

    /**
     * API通信を実行せず、指定した年度の現在の状態を返します。
     * @param year 対象年度
     * @return 保持中のデータと利用状態
     */
    public synchronized LoadResult peek(int year) {
        // 期限切れの部分データは再利用せず、正常データは更新失敗に備えて残します。
        var data = entries.get(year);
        if (data == null) {
            return unavailable();
        }
        if (!data.complete()) {
            if (data.logoReferenceYear() != currentYear() || !now().isBefore(data.fetchedAt().plusSeconds(60))) {
                entries.remove(year);
                return unavailable();
            }
            return new LoadResult(State.PARTIAL, data, data.warnings());
        }

        // 年越し直後は過去の基準名によるロゴの誤表示を防止します。
        Duration ttl = year == currentYear() ? Duration.ofMinutes(30) : Duration.ofHours(24);
        if (data.logoReferenceYear() != currentYear()) {
            return stale(data.withoutLogos());
        }
        if (failures.containsKey(year) || !now().isBefore(data.fetchedAt().plus(ttl))) {
            return stale(data);
        }
        return new LoadResult(State.FRESH, data, data.warnings());
    }

    /** 指定球団と年度別球団情報の不一致を取得障害と区別します。 */
    static final class InvalidTeam extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;
    }

    LoadResult get(int year, boolean manual, Supplier<MlbPlayerSeasonData> loader) {
        // 同年度の取得担当が球団指定を誤った場合だけ、待機者自身の条件で再判定します。
        LoadResult result;
        do {
            result = getOrJoin(year, manual, loader);
        } while (result == null);
        return result;
    }

    private LoadResult getOrJoin(int year, boolean manual, Supplier<MlbPlayerSeasonData> loader) {
        // 入力可能な年度だけを管理し、同じ年度の更新要求を一つにまとめます。
        if (year < 2000 || year > currentYear()) {
            throw new IllegalArgumentException("年度が対象外です。");
        }
        CompletableFuture<LoadResult> task;
        boolean owner;
        MlbPlayerSeasonData previous;
        synchronized (this) {
            task = pending.get(year);
            owner = task == null;
            LoadResult cached = peek(year);
            previous = cached.data();
            if (owner) {
                failures.entrySet().removeIf(e -> !entries.containsKey(e.getKey()) && !now().isBefore(e.getValue()));
                if (!manual && cached.state() == State.FRESH) {
                    LOG.debug("{}年度 キャッシュ利用", year);
                    return cached;
                }
                if (!manual && now().isBefore(failures.getOrDefault(year, Instant.MIN))) {
                    LOG.warn("{}年度 自動再取得を抑止します。", year);
                    return cached;
                }
                if (pending.size() >= LIMIT) {
                    LOG.warn("{}年度 同時取得上限のため取得を抑止します。", year);
                    return new LoadResult(cached.state(), previous, List.of("同時取得の上限に達しました。"));
                }
                task = new CompletableFuture<>();
                pending.put(year, task);
            }
        }

        // 通信と待機は必ずキャッシュのロック外で実行します。
        if (!owner) {
            return task.join();
        }
        try {
            MlbPlayerSeasonData loaded = null;
            try {
                loaded = loader.get();
                if (loaded == null || loaded.season() != year || loaded.logoReferenceYear() != currentYear()
                        || (previous != null && previous.complete() && !previous.players().isEmpty()
                        && loaded.players().isEmpty())) {
                    throw new IllegalStateException("更新データ不整合");
                }
            } catch (InvalidTeam ex) {
                // 不正な球団指定は年度の失敗として記録せず、待機者に再判定を通知します。
                synchronized (this) {
                    pending.remove(year, task);
                }
                task.complete(null);
                throw ex;
            } catch (RuntimeException ex) {
                LOG.error("{}年度 必須取得またはデータ統合失敗 ({})", year, ex.getClass().getSimpleName());
                loaded = null;
            }
            LoadResult result = publish(year, previous, loaded);
            task.complete(result);
            return result;
        } catch (RuntimeException | Error ex) {
            // 公開中の予期しない例外でも待機者を解放します。
            task.completeExceptionally(ex);
            throw ex;
        } finally {
            synchronized (this) {
                pending.remove(year, task);
            }
        }
    }

    private synchronized LoadResult publish(int year, MlbPlayerSeasonData old, MlbPlayerSeasonData loaded) {
        // 完全な更新だけが過去の正常データを置換できるようにします。
        if (loaded != null && loaded.complete()) {
            failures.remove(year);
        } else {
            failures.put(year, now().plusSeconds(60));
            if (old != null && old.complete()) {
                LOG.warn("{}年度 旧正常データを利用します。", year);
                loaded = old;
            } else if (loaded == null) {
                entries.remove(year);
                return unavailable();
            } else {
                LOG.warn("{}年度 部分データを利用します。", year);
            }
        }

        // アクセス順で最も古い年度を取り除き、確定データを最大3年度に制限します。
        entries.put(year, loaded);
        LOG.info("{}年度 キャッシュ更新 {}人", year, loaded.players().size());
        if (entries.size() > LIMIT) {
            LOG.info("{}年度 キャッシュ削除", entries.pollFirstEntry().getKey());
        }
        return peek(year);
    }

    private LoadResult stale(MlbPlayerSeasonData data) {
        // 正常取得時の日時とデータを維持して注意を促します。
        return new LoadResult(State.STALE, data, List.of("前回取得したデータを表示しています。"));
    }

    private LoadResult unavailable() {
        // 取得不能と正常な検索結果0件を区別します。
        return new LoadResult(State.UNAVAILABLE, null, List.of("年度別選手情報を取得できません。"));
    }
}
