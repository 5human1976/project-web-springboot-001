package uechi.comparisons.hitting;


import uechi.rankings.hitting.MlbHittingStats;
import uechi.rankings.hitting.MlbHittingSeasonData.GameType;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.zip.GZIPInputStream;

import org.springframework.stereotype.Service;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import uechi.MlbApiThrottle;

/**
 * 【ソースファイル名】
 * MlbHittingHistoryService.java
 *
 * 【概要】
 * 選手別打撃履歴を取得し、各年の合算行を選択します。
 *
 * 【作成日】2026-12-21
 * 【最終更新日】2026-12-21
 *
 * @author masa
 * @version 1.0
 */
@Service
public class MlbHittingHistoryService {
    private static final String BASE = "https://statsapi.mlb.com/api/v1/";
    static final int WIRE_LIMIT = 8 * 1024 * 1024;
    static final int DECODED_LIMIT = 16 * 1024 * 1024;
    private final HttpClient client;
    private final JsonMapper mapper;
    private final MlbApiThrottle throttle;

    MlbHittingHistoryService(HttpClient client, JsonMapper mapper, MlbApiThrottle throttle) {
        // 選手一覧と共通の通信基盤を注入します。
        this.client = client;
        this.mapper = mapper;
        this.throttle = throttle;
    }

    record Deadline(long end) {
        static Deadline after(Duration duration) {
            // 壁時計の補正を受けない経過時間で処理全体の上限を設定します。
            return new Deadline(System.nanoTime() + duration.toNanos());
        }

        long remaining() {
            // 割込みと期限到達のどちらでも新しい処理を中止します。
            long nanos = end - System.nanoTime();
            if (nanos <= 0 || Thread.currentThread().isInterrupted()) {
                throw new IllegalStateException("取得期限超過または中断");
            }
            return nanos;
        }
    }

    /** 受信量を購読中に検査し、上限を超えるバッファを蓄積する前に通信を停止します。 */
    static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final HttpResponse.BodySubscriber<byte[]> body = HttpResponse.BodySubscribers.ofByteArray();
        private Flow.Subscription subscription;
        private int remaining = WIRE_LIMIT;

        /**
         * 受信結果を非同期に取得します。
         * @return 本文または受信失敗を通知する完了ステージ
         */
        @Override
        public CompletionStage<byte[]> getBody() {
            // 呼出元で本文受信完了まで期限付きで待機できるようにします。
            return body.getBody();
        }

        /**
         * 本文の受信と中止に使う購読を開始します。
         * @param subscription HTTPクライアントの購読
         */
        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            // 容量超過時に購読を解除できるようにします。
            this.subscription = subscription;
            body.onSubscribe(subscription);
        }

        /**
         * 受信上限内のデータだけを本文に追加します。
         * @param buffers 今回受信したバッファの一覧
         */
        @Override
        public void onNext(List<ByteBuffer> buffers) {
            // Content-Lengthが省略された応答でも全チャンクの合計を制限します。
            for (var buffer : buffers) {
                if (buffer.remaining() > remaining) {
                    subscription.cancel();
                    body.onError(new IOException("打撃履歴の受信上限超過"));
                    return;
                }
                remaining -= buffer.remaining();
            }
            body.onNext(buffers);
        }

        /**
         * 本文を破棄して受信の失敗を通知します。
         * @param error 通信中に発生したエラー
         */
        @Override
        public void onError(Throwable error) {
            // 受信途中のエラーを待機中の処理へ通知します。
            body.onError(error);
        }

        /** 受信した本文を確定します。 */
        @Override
        public void onComplete() {
            // 全チャンクの受信が完了したことを通知します。
            body.onComplete();
        }
    }

    private HttpResponse.BodySubscriber<byte[]> receive(HttpResponse.ResponseInfo info) {
        // 本文の受信に失敗しても429の抑止は選手一覧・打撃ランキングと共有します。
        if (info.statusCode() == 429) {
            throttle.recordLimit(info.headers().firstValue("Retry-After").orElse("").strip());
        }
        // エラー応答にも通常の本文と同じ受信上限を適用します。
        return new LimitedBody();
    }

    static byte[] decode(byte[] bytes, List<String> encodings, Deadline deadline) {
        // 単一のgzipか非圧縮だけを受け付け、符号化方式を推測した再試行を防止します。
        deadline.remaining();
        require(bytes.length <= WIRE_LIMIT && encodings.size() <= 1);
        if (encodings.isEmpty() || "identity".equalsIgnoreCase(encodings.getFirst().strip())) {
            return bytes;
        }
        require("gzip".equalsIgnoreCase(encodings.getFirst().strip()));

        // 展開を分割して上限と期限を検査し、終端のCRC検証後にだけ本文を返します。
        try (var gzip = new GZIPInputStream(new ByteArrayInputStream(bytes))) {
            var output = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            for (int length; (length = gzip.read(buffer)) != -1;) {
                deadline.remaining();
                require(length <= DECODED_LIMIT - output.size());
                output.write(buffer, 0, length);
            }
            deadline.remaining();
            return output.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException("打撃履歴のgzip展開失敗", ex);
        }
    }

    private JsonNode get(String path, Deadline deadline) {
        // 本文を受信するまでの待機にも個別通信の残り時間を適用します。
        long start = System.nanoTime();
        long budget = Math.min(TimeUnit.SECONDS.toNanos(30), deadline.remaining());
        var individual = new Deadline(start + budget);
        var request = HttpRequest.newBuilder(URI.create(BASE + path))
                .header("Accept-Encoding", "gzip").timeout(Duration.ofNanos(budget)).GET().build();
        deadline.remaining();
        if (throttle.limited()) {
            throw new IllegalStateException("MLB API通信抑止中");
        }
        var pending = client.sendAsync(request, this::receive);
        try {
            var response = pending.get(Math.min(deadline.remaining(), individual.remaining()), TimeUnit.NANOSECONDS);
            individual.remaining();
            require(response.statusCode() == 200);
            byte[] json = decode(response.body(), response.headers().allValues("Content-Encoding"), deadline);
            // JSONの前後で全体の期限を検査し、末尾に余分な値がある応答も拒否します。
            deadline.remaining();
            JsonNode root = mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readTree(json);
            deadline.remaining();
            require(root != null && root.isObject());
            return root;
        } catch (InterruptedException ex) {
            // 外側の取得処理でも中断を検知できるよう割込み状態を復元します。
            Thread.currentThread().interrupt();
            throw new IllegalStateException("通信中断", ex);
        } catch (ExecutionException | TimeoutException ex) {
            throw new IllegalStateException("MLB API通信失敗", ex);
        } finally {
            // 期限超過で受信中の通信には取消を要求します。
            if (!pending.isDone()) {
                pending.cancel(true);
            }
        }
    }

    static void require(boolean valid) {
        // 不正な応答を正常な空データとして公開しないようにします。
        if (!valid) {
            throw new IllegalStateException("MLB API応答の不整合");
        }
    }

    record History(Map<Integer, MlbHittingStats> years, java.time.Instant fetchedAt, List<String> warnings) {
        History {
            // キャッシュ内の年度成績を変更できないようにします。
            years = Map.copyOf(years);
            warnings = List.copyOf(warnings);
        }
    }

    History fetch(long id, GameType type, Deadline deadline) {
        // 選手と試合区分を固定し、全年度を一度に取得します。
        var root = get("people/" + id + "/stats?stats=yearByYear&group=hitting&sportId=1&gameType=" + type, deadline);
        return parse(root, id, type, java.time.Year.now(java.time.ZoneId.of("Asia/Tokyo")).getValue());
    }

    History parse(JsonNode root, long id, GameType type, int current) {
        // 別選手や他区分の履歴が混入した応答を拒否します。
        var blocks = root.path("stats");
        require(blocks.isArray() && blocks.size() == 1);
        var block = blocks.path(0);
        var rows = block.path("splits");
        require("hitting".equals(block.path("group").path("displayName").asString(""))
                && "yearByYear".equals(block.path("type").path("displayName").asString(""))
                && rows.isArray() && (!block.has("totalSplits") || block.path("totalSplits").asInt(-1) == rows.size()));
        Map<Integer, List<JsonNode>> groups = new LinkedHashMap<>();
        for (var row : rows) {
            var player = row.path("player").path("id");
            require(player.isIntegralNumber() && player.canConvertToLong() && player.asLong() == id
                    && row.path("sport").path("id").asInt(-1) == 1
                    && type.name().equals(row.path("gameType").asString("")));
            String season = row.path("season").asString("");
            require(season.matches("[0-9]{4}") && Integer.parseInt(season) <= current);
            int year = Integer.parseInt(season);
            if (year >= 2000) {
                groups.computeIfAbsent(year, key -> new ArrayList<>()).add(row);
            }
        }
        // 移籍年は一意な年度合算だけを採用し、矛盾した年を除外します。
        Map<Integer, MlbHittingStats> years = new LinkedHashMap<>();
        List<String> warnings = new ArrayList<>();
        groups.forEach((year, list) -> {
            var totals = list.stream().filter(r -> r.path("numTeams").asInt(1) > 1).toList();
            var clubs = list.stream().filter(r -> r.path("numTeams").asInt(1) == 1)
                    .map(r -> r.path("team").path("id").asLong(-1)).distinct().toList();
            JsonNode selected = null;
            if (list.size() == 1) {
                selected = list.getFirst();
            } else if (totals.size() == 1 && clubs.size() == list.size() - 1
                    && clubs.stream().allMatch(team -> team > 0)
                    && totals.getFirst().path("numTeams").asInt() == clubs.size()) {
                selected = totals.getFirst();
            }
            if (selected == null || !selected.path("stat").isObject() || selected.path("stat").isEmpty()) {
                warnings.add(year + "年の合算成績を確認できません。");
            } else {
                years.put(year, MlbHittingStats.parse(selected.path("stat")));
            }
        });
        return new History(years, java.time.Instant.now(), warnings);
    }
}
