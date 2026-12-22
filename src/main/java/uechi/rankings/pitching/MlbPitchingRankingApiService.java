package uechi.rankings.pitching;

import static uechi.MlbJsonUtils.getBattingStat;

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
import java.util.stream.Collectors;
import java.util.zip.GZIPInputStream;

import org.springframework.stereotype.Service;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import uechi.MlbApiThrottle;
import uechi.rankings.pitching.MlbPitchingSeasonData.Key;

/**
 * 【ソースファイル名】
 * MlbPitchingRankingApiService.java
 *
 * 【概要】
 * 年度別投手成績と補助情報を順次取得し、ページ境界と応答の整合性を確認します。
 *
 * 【作成日】2026-12-18
 * 【最終更新日】2026-12-22
 *
 * @author masa
 * @version 1.0
 */
@Service
public class MlbPitchingRankingApiService {
    private static final String BASE = "https://statsapi.mlb.com/api/v1/";
    static final int MEMBERSHIP_BATCH = 120;
    static final int WIRE_LIMIT = 8 * 1024 * 1024;
    static final int DECODED_LIMIT = 16 * 1024 * 1024;
    private final HttpClient client;
    private final JsonMapper mapper;
    private final MlbApiThrottle throttle;

    MlbPitchingRankingApiService(HttpClient client, JsonMapper mapper, MlbApiThrottle throttle) {
        // 選手一覧と共通の通信基盤を注入します。
        this.client = client;
        this.mapper = mapper;
        this.throttle = throttle;
    }

    /**
     * 年度比較用の投手履歴を、年度取得と同じ通信制限で取得します。
     * @param playerId 選手ID
     * @param type 共通の試合区分
     * @param endNanos 単調時計基準の終了時刻
     * @return 検証前の年度履歴応答
     * @throws IllegalStateException 通信失敗または期限切れの場合
     */
    public JsonNode pitchingHistory(long playerId, MlbPitchingSeasonData.GameType type, long endNanos) {
        // 固定の投手履歴パスだけを許可し、共通の受信・展開上限と429制御を適用します。
        require(playerId > 0 && type != null);
        return get("people/" + playerId + "/stats?stats=yearByYear&group=pitching&sportId=1&gameType=" + type,
                new Deadline(endNanos));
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
                    body.onError(new IOException("投手成績の受信上限超過"));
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
            throw new IllegalStateException("投手成績のgzip展開失敗", ex);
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

    static Long id(JsonNode node) {
        // 名前や文字列表現を識別子の代用にしないよう正の整数だけを採用します。
        var value = node.path("id");
        return value.isIntegralNumber() && value.canConvertToLong() && value.asLong() > 0 ? value.asLong() : null;
    }

    private static void checkType(JsonNode node, Key key) {
        // 応答側に区分がある場合は取得要求と照合します。
        if (node.has("gameType")) {
            require(key.gameType().name().equals(node.path("gameType").asString("")));
        }
    }

    private static JsonNode pitching(JsonNode root, Key key) {
        // 区分をまたいだ合算や別グループの誤採用を防止します。
        checkType(root, key);
        var groups = root.path("stats");
        require(groups.isArray() && groups.size() == 1);
        var block = groups.get(0);
        checkType(block, key);
        require("pitching".equals(block.path("group").path("displayName").asString(""))
                && (!block.has("type") || "season".equals(block.path("type").path("displayName").asString("")))
                && block.path("splits").isArray());
        return block;
    }

    private static void checkRow(JsonNode row, Key key) {
        // 年度、競技、統計本体を受信行ごとに検証します。
        checkType(row, key);
        require(row.path("season").isString() && Integer.toString(key.season()).equals(row.get("season").asString())
                && (!row.has("sport") || Long.valueOf(1).equals(id(row.path("sport"))))
                && row.path("stat").isObject() && !row.path("stat").isEmpty());
    }

    Map<Long, JsonNode> stats(Key key, boolean qualified, Deadline deadline) {
        // 所属条件で成績が分割されないようMLB全体を同じ条件で取得します。
        String pool = qualified ? "Qualified" : "All";
        String path = "stats?stats=season&group=pitching&season=" + key.season()
                + "&sportIds=1&gameType=" + key.gameType() + "&playerPool=" + pool
                + "&hydrate=person&limit=5000&offset=";
        Map<Long, JsonNode> rows = new LinkedHashMap<>();
        int total = -1;
        do {
            var block = pitching(get(path + rows.size(), deadline), key);
            Integer count = getBattingStat(block, "totalSplits");
            require(count != null && count >= 0 && (total < 0 || total == count)
                    && (!block.has("playerPool") || pool.equalsIgnoreCase(block.path("playerPool").asString(""))));
            total = count;
            // ページごとに必ず件数が進むことを確認し、同順位の補助配列は除外します。
            var page = block.get("splits");
            require((total == 0 || !page.isEmpty()) && page.size() <= total - rows.size());
            for (var row : page) {
                deadline.remaining();
                checkRow(row, key);
                Long player = id(row.path("player"));
                require(player != null && rows.putIfAbsent(player, row) == null);
            }
        } while (rows.size() < total);
        return rows;
    }

    private Map<Long, JsonNode> indexed(String path, String field, Deadline deadline) {
        // マスターと補助応答をIDで一意に索引化します。
        var nodes = get(path, deadline).path(field);
        require(nodes.isArray());
        Map<Long, JsonNode> result = new LinkedHashMap<>();
        for (var node : nodes) {
            deadline.remaining();
            Long key = id(node);
            require(key != null && result.putIfAbsent(key, node) == null);
        }
        return result;
    }

    Map<Long, JsonNode> teams(int year, Deadline deadline) {
        // 年度違いの球団名で検索やロゴ判定を行わないようにします。
        var result = indexed("teams?sportId=1&season=" + year, "teams", deadline);
        require(!result.isEmpty());
        for (var team : result.values()) {
            require(!team.has("season") || Integer.valueOf(year).equals(getBattingStat(team, "season")));
        }
        return result;
    }

    Map<Long, JsonNode> names(int year, Deadline deadline) {
        // 日本語表記だけを年度単位で一括補完します。
        return indexed("sports/1/players?season=" + year + "&language=ja&fields=people,id,fullName,"
                + "firstName,lastName,lastFirstName", "people", deadline);
    }

    Map<Long, List<Long>> memberships(Key key, List<Long> ids, Deadline deadline) {
        // 移籍選手だけをまとめて照会し、合算成績と球団別成績を分離します。
        require(!ids.isEmpty() && ids.size() <= MEMBERSHIP_BATCH);
        String path = "people?personIds=" + ids.stream().map(String::valueOf).collect(Collectors.joining(","))
                + "&hydrate=stats(group=%5Bpitching%5D,type=%5Bseason%5D,season=" + key.season()
                + ",gameType=" + key.gameType() + ")"
                + "&fields=people,id,fullName,stats,group,displayName,splits,season,team,name,numTeams,stat,"
                + "gamesPlayed,gamesStarted,inningsPitched,outs,wins,losses,earnedRuns,strikeOuts,hits,baseOnBalls";
        var people = indexed(path, "people", deadline);
        require(ids.containsAll(people.keySet()));
        Map<Long, List<Long>> clubs = new LinkedHashMap<>();
        for (var person : people.entrySet()) {
            deadline.remaining();
            var splits = pitching(person.getValue(), key).get("splits");
            List<Long> played = new ArrayList<>();
            for (var split : splits) {
                checkRow(split, key);
                if (split.has("team")) {
                    // アウトを取れなかった球団も登板実績があれば採用します。
                    Long team = id(split.path("team"));
                    Integer games = getBattingStat(split.path("stat"), "gamesPlayed");
                    require(team != null && games != null && games > 0 && !played.contains(team));
                    played.add(team);
                }
            }
            clubs.put(person.getKey(), List.copyOf(played));
        }
        return clubs;
    }
}
