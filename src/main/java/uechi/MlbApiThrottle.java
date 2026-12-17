package uechi;

import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.atomic.AtomicReference;

import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 【ソースファイル名】
 * MlbApiThrottle.java
 *
 * 【概要】
 * 選手一覧と打撃ランキングでMLB APIの再開可能時刻を共有します。
 *
 * 【作成日】2026-12-17
 * 【最終更新日】2026-12-17
 *
 * @author masa
 * @version 1.0
 */
@Component
public final class MlbApiThrottle {
    private final AtomicReference<Instant> blockedUntil = new AtomicReference<>(Instant.MIN);
    private final Clock clock;

    public MlbApiThrottle() {
        // アプリケーション内で共通の実時刻を使用します。
        this(Clock.systemUTC());
    }

    public MlbApiThrottle(Clock clock) {
        // テストでは再開時刻を再現できる時計を使用します。
        this.clock = clock;
    }

    /**
     * MLB APIへの新しい要求を抑止すべきか判定します。
     * @return 再開可能時刻より前ならtrue
     */
    public boolean limited() {
        // 最新の制限時刻を全取得処理から参照します。
        return clock.instant().isBefore(blockedUntil.get());
    }

    /**
     * HTTP 429の再開可能時刻を登録し、既存の制限より早い再開を防止します。
     * @param header Retry-Afterの値（欠損時は空文字）
     */
    public void recordLimit(String header) {
        // 秒数とHTTP日時の両形式を解釈し、不正値や過去日時には60秒を適用します。
        Instant now = clock.instant();
        Instant until;
        try {
            until = header.matches("[0-9]+") ? now.plusSeconds(Long.parseLong(header))
                    : ZonedDateTime.parse(header, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
        } catch (DateTimeException | ArithmeticException | NumberFormatException ex) {
            until = now.plusSeconds(60);
        }
        // 並行した要求からの通知でも長い方の制限を維持します。
        Instant deadline = until.isAfter(now) ? until : now.plusSeconds(60);
        blockedUntil.accumulateAndGet(deadline, (a, b) -> a.isAfter(b) ? a : b);
        LoggerFactory.getLogger(MlbApiThrottle.class).warn("MLB API HTTP 429、再開可能時刻 {}", blockedUntil.get());
    }
}
