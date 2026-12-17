package uechi.rankings.hitting;

import static uechi.MlbJsonUtils.getBattingStat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import uechi.MlbApiThrottle;
import uechi.rankings.hitting.MlbHittingSeasonData.Key;

/**
 * 【ソースファイル名】
 * MlbHittingRankingApiService.java
 *
 * 【概要】
 * 年度別打撃成績と補助情報を順次取得し、ページ境界と応答の整合性を確認します。
 *
 * 【作成日】2026-12-17
 * 【最終更新日】2026-12-17
 *
 * @author masa
 * @version 1.0
 */
@Service
public class MlbHittingRankingApiService {
    private static final String BASE = "https://statsapi.mlb.com/api/v1/";
    private final HttpClient client;
    private final JsonMapper mapper;
    private final MlbApiThrottle throttle;

    MlbHittingRankingApiService(HttpClient client, JsonMapper mapper, MlbApiThrottle throttle) {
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

    private JsonNode get(String path, Deadline deadline) {
        // 本文を受信するまでの待機にも個別通信の残り時間を適用します。
        long budget = Math.min(TimeUnit.SECONDS.toNanos(30), deadline.remaining());
        long end = System.nanoTime() + budget;
        var request = HttpRequest.newBuilder(URI.create(BASE + path)).timeout(Duration.ofNanos(budget)).GET().build();
        deadline.remaining();
        if (throttle.limited()) {
            throw new IllegalStateException("MLB API通信抑止中");
        }
        var pending = client.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray());
        try {
            var response = pending.get(Math.min(deadline.remaining(), end - System.nanoTime()), TimeUnit.NANOSECONDS);
            if (response.statusCode() == 429) {
                throttle.recordLimit(response.headers().firstValue("Retry-After").orElse("").strip());
            }
            require(response.statusCode() == 200 && end - System.nanoTime() > 0);
            // JSONの前後で全体の期限を検査し、末尾に余分な値がある応答も拒否します。
            deadline.remaining();
            JsonNode root = mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readTree(response.body());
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

    private static JsonNode hitting(JsonNode root, Key key) {
        // 区分をまたいだ合算や別グループの誤採用を防止します。
        checkType(root, key);
        var groups = root.path("stats");
        require(groups.isArray() && groups.size() == 1);
        var block = groups.get(0);
        checkType(block, key);
        require("hitting".equals(block.path("group").path("displayName").asString(""))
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
        String path = "stats?stats=season&group=hitting&season=" + key.season()
                + "&sportIds=1&gameType=" + key.gameType() + "&playerPool=" + pool
                + (qualified ? "" : "&hydrate=person") + "&limit=5000&offset=";
        Map<Long, JsonNode> rows = new LinkedHashMap<>();
        int total = -1;
        do {
            var block = hitting(get(path + rows.size(), deadline), key);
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
        require(!ids.isEmpty() && ids.size() <= 250);
        String path = "people?personIds=" + ids.stream().map(String::valueOf).collect(Collectors.joining(","))
                + "&hydrate=stats(group=%5Bhitting%5D,type=%5Bseason%5D,season=" + key.season()
                + ",gameType=" + key.gameType() + ")";
        var people = indexed(path, "people", deadline);
        require(ids.containsAll(people.keySet()));
        Map<Long, List<Long>> clubs = new LinkedHashMap<>();
        for (var person : people.entrySet()) {
            var splits = hitting(person.getValue(), key).get("splits");
            List<Long> played = new ArrayList<>();
            for (var split : splits) {
                checkRow(split, key);
                if (split.has("team")) {
                    // 打席がなくても試合に出場した球団は残します。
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
