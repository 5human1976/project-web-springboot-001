package uechi.players;

import static uechi.MlbJsonUtils.getBattingStat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import uechi.players.MlbPlayerSeasonData.TeamOption;

/**
 * 【ソースファイル名】
 * MlbPlayerListApiService.java
 *
 * 【概要】
 * MLBの年度別選手一覧に必要なAPIを呼び出し、応答の構造と取得件数を検証します。
 *
 * 【作成日】2026-12-15
 * 【最終更新日】2026-12-16
 *
 * @author masa
 * @version 1.0
 */
@Service
public class MlbPlayerListApiService {
    private static final Logger LOG = LoggerFactory.getLogger(MlbPlayerListApiService.class);
    private static final String BASE = "https://statsapi.mlb.com/api/v1/";
    private static final List<String> GROUPS = List.of("hitting", "pitching", "fielding");
    private static final String GROUP = String.join(",", GROUPS);
    private static final String FIELDS = "stats,totalSplits,group,displayName,splits,season,player,id,stat,"
            + "gamesPlayed,team,numTeams,position,code,abbreviation";
    private final HttpClient client;
    private final JsonMapper mapper;
    private final Clock clock;
    private final AtomicReference<Instant> blockedUntil = new AtomicReference<>(Instant.MIN);

    @Autowired
    public MlbPlayerListApiService(HttpClient client, JsonMapper mapper) {
        // 共有のHTTPクライアントとJackson 3を利用します。
        this(client, mapper, Clock.systemUTC());
    }

    MlbPlayerListApiService(HttpClient client, JsonMapper mapper, Clock clock) {
        // 再試行可能時刻をテストでも再現できるようにします。
        this.client = client;
        this.mapper = mapper;
        this.clock = clock;
    }

    /** 要求区分は応答に含まれないため呼び出し側で識別します。 */
    enum GameType { R, P }

    /** 球団合算行と位置別行を判別するための出場情報です。 */
    record StatRow(long player, String group, Long team, int teamCount, String position, int games) {}

    /** 外部応答の内容を画面やログに露出させないための取得失敗です。 */
    static class Failure extends RuntimeException {
        Failure(String message) {
            super(message);
        }
    }

    boolean limited() {
        // 年度と手動更新の有無にかかわらず同じホストの期限を参照します。
        return clock.instant().isBefore(blockedUntil.get());
    }

    private void throttle(String header) {
        // 秒数とHTTP日時の両形式を解釈し、不正値や過去日時には60秒を適用します。
        Instant now = clock.instant();
        Instant until;
        try {
            until = header.matches("[0-9]+") ? now.plusSeconds(Long.parseLong(header))
                    : ZonedDateTime.parse(header, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
        } catch (DateTimeException | ArithmeticException | NumberFormatException ex) {
            until = now.plusSeconds(60);
        }
        Instant deadline = until.isAfter(now) ? until : now.plusSeconds(60);
        blockedUntil.accumulateAndGet(deadline, (a, b) -> a.isAfter(b) ? a : b);
        LOG.warn("MLB API HTTP 429、再開可能時刻 {}", blockedUntil.get());
    }

    /** 年度取得ごとに通信件数と処理期限を管理します。 */
    final class Session {
        private int calls;
        private boolean stopped;
        private final Instant deadline = clock.instant().plusSeconds(120);

        boolean stopped() {
            // ホスト制限に遭遇した年度処理は、制限解除後も同じ処理内では再開しないようにします。
            stopped |= limited() || !clock.instant().isBefore(deadline);
            return stopped;
        }

        int calls() {
            // 実際に送信を試みた回数を集計します。
            return calls;
        }

        private JsonNode get(String path) {
            // 送信直前にホスト制限と年度取得全体の期限を確認します。
            if (stopped() || Thread.currentThread().isInterrupted()) {
                throw new Failure("通信抑止中または取得期限超過");
            }
            HttpRequest request = HttpRequest.newBuilder(URI.create(BASE + path))
                    .timeout(Duration.ofSeconds(30)).GET().build();
            try {
                // HTTPエラーをJSONの空配列と区別し、自動再試行は行いません。
                calls++;
                var response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                if (response.statusCode() == 429) {
                    stopped = true;
                    throttle(response.headers().firstValue("Retry-After").orElse("").strip());
                }
                if (response.statusCode() != 200) {
                    throw new Failure("HTTP " + response.statusCode());
                }
                JsonNode root = mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                        .readTree(response.body());
                require(root != null && root.isObject());
                return root;
            } catch (InterruptedException ex) {
                // 呼び出し元で中断を検出できるように割り込み状態を復元します。
                Thread.currentThread().interrupt();
                throw new Failure("通信中断");
            } catch (IOException | JacksonException ex) {
                throw new Failure("通信またはJSON解析失敗");
            }
        }

        Map<Long, JsonNode> players(int season, boolean japanese) {
            // 日本語版は名前の照合に必要な項目だけを取得します。
            String suffix = japanese ? "&language=ja&fields=people,id,fullName,firstName,lastName,lastFirstName" : "";
            return indexed(get("sports/1/players?season=" + season + suffix), "people");
        }

        Map<Long, TeamOption> teams(int season) {
            // 名称とリーグ・地区を指定年度のマスタで確定します。
            Map<Long, TeamOption> result = new LinkedHashMap<>();
            indexed(get("teams?sportId=1&season=" + season), "teams").forEach((id, node) -> {
                require(!node.has("season") || Integer.valueOf(season).equals(getBattingStat(node, "season")));
                result.put(id, new TeamOption(id, text(node, "name"), text(node, "abbreviation"),
                        getBattingStat(node.path("league"), "id"), getBattingStat(node.path("division"), "id")));
            });
            require(!result.isEmpty());
            return result;
        }

        Map<Long, JsonNode> people(List<Long> ids, int season, GameType type) {
            // 区分の指定がないときは不足したプロフィールだけを取得します。
            Set<Long> expected = new LinkedHashSet<>(ids);
            require(!expected.isEmpty() && expected.size() <= 250 && expected.stream().allMatch(id -> id > 0));
            String path = "people?personIds=" + expected.stream().map(String::valueOf).collect(Collectors.joining(","));
            if (type != null) {
                path += "&hydrate=stats(group=%5B" + GROUP + "%5D,type=%5Bseason%5D,season=" + season
                        + ",gameType=" + type + "),rosterEntries&fields=people," + FIELDS
                        + ",rosterEntries,jerseyNumber,startDate,endDate";
            }

            // 不足・余剰・重複のある応答はそのバッチの取得失敗とします。
            Map<Long, JsonNode> received = indexed(get(path), "people");
            require(received.keySet().equals(expected));
            return received;
        }

        Map<Long, Set<String>> roster(long team, int year) {
            // 同一選手の全行を参照し、先頭ゼロを含む文字列として背番号を集約します。
            JsonNode root = get("teams/" + team + "/roster?rosterType=fullSeason&season=" + year);
            require(!root.has("teamId") || Long.valueOf(team).equals(id(root.path("teamId"))));
            Map<Long, Set<String>> numbers = new LinkedHashMap<>();
            for (JsonNode entry : array(root, "roster")) {
                Long player = id(entry.path("person").path("id"));
                String number = text(entry, "jerseyNumber");
                if (player != null && number != null && number.matches("[0-9]+")) {
                    numbers.computeIfAbsent(player, key -> new LinkedHashSet<>()).add(number);
                }
            }
            return numbers;
        }

        private Map<String, JsonNode> groups(int year, GameType type, String group, int offset) {
            // 混合要求の後は不足した群だけを単独で取得します。
            String path = "stats?stats=season&group=" + group + "&season=" + year
                    + "&sportIds=1&gameType=" + type + "&playerPool=All&limit=5000&fields=" + FIELDS;
            JsonNode root = get(offset < 0 ? path : path + "&offset=" + offset);
            Map<String, JsonNode> result = new LinkedHashMap<>();
            for (JsonNode node : array(root, "stats")) {
                String key = text(node.path("group"), "displayName");
                require(key != null && result.putIfAbsent(key, node) == null);
            }
            require(result.keySet().equals(GROUP.equals(group) ? Set.copyOf(GROUPS) : Set.of(group)));
            return result;
        }

        List<StatRow> stats(int year, GameType type) {
            // 行数の照合が完了するまで0試合の行も含めて取り扱います。
            Map<String, JsonNode> initial = groups(year, type, GROUP, -1);
            List<StatRow> result = new ArrayList<>();
            for (String group : GROUPS) {
                JsonNode first = initial.get(group);
                int total = count(first);
                require(total <= 100_000);
                List<StatRow> rows = new ArrayList<>();
                Set<RowKey> seen = new HashSet<>();
                readPage(first, year, group, total, rows, seen);
                if (rows.size() < total) {
                    // 群を切り替えた際の並びの差を避け、単独群を先頭から取得します。
                    rows.clear();
                    seen.clear();
                    for (int page = 0; rows.size() < total; page++) {
                        require(page < 100);
                        JsonNode next = groups(year, type, group, rows.size()).get(group);
                        readPage(next, year, group, total, rows, seen);
                    }
                }
                result.addAll(rows);
            }
            return result;
        }
    }

    /** 試合数が変化しても同じ成績行を二重に採用しないための識別子です。 */
    private record RowKey(long player, Long team, String position, boolean aggregate) {}

    private static void readPage(JsonNode page, int year, String group, int total,
            List<StatRow> rows, Set<RowKey> seen) {
        // 総数の変動・過剰・途中の空ページを拒否し、オフセットの進行を保証します。
        JsonNode splits = array(page, "splits");
        require(count(page) == total && splits.size() <= total - rows.size() && (total == 0 || !splits.isEmpty()));
        for (JsonNode split : splits) {
            Long player = id(split.path("player").path("id"));
            require(player != null);
            StatRow row = stat(split, year, group, player);
            require(seen.add(new RowKey(player, row.team(), row.position(), row.teamCount() > 1)));
            rows.add(row);
        }
    }

    private static int count(JsonNode group) {
        // 負数や不正な総件数を空の応答から区別します。
        Integer count = getBattingStat(group, "totalSplits");
        require(count != null && count >= 0);
        return count;
    }

    static StatRow stat(JsonNode split, int year, String group, long player) {
        // 違う年度や別人の成績が混ざっていないか検証します。
        require(Integer.toString(year).equals(text(split, "season")));
        require(!split.has("player") || Long.valueOf(player).equals(id(split.path("player").path("id"))));
        Integer games = getBattingStat(split.path("stat"), "gamesPlayed");
        Integer teams = getBattingStat(split, "numTeams");
        require(games != null && games >= 0);
        require(!split.has("numTeams") || (teams != null && teams > 0));
        // 球団IDと所属数がともに欠ける場合は件数未確定として球団別補完へ回します。
        Long team = id(split.path("team").path("id"));
        int teamCount = teams != null ? teams : (team == null ? 0 : 1);
        return new StatRow(player, group, team, teamCount,
                text(split.path("position"), "abbreviation"), games);
    }

    private static Map<Long, JsonNode> indexed(JsonNode root, String field) {
        // IDの欠落と重複を検出してから一括応答を索引化します。
        var result = new LinkedHashMap<Long, JsonNode>();
        for (JsonNode item : array(root, field)) {
            Long key = id(item.path("id"));
            require(key != null && result.putIfAbsent(key, item) == null);
        }
        return result;
    }

    static JsonNode array(JsonNode root, String key) {
        // 配列の欠落を明示的な空配列から区別します。
        JsonNode value = root.path(key);
        require(value.isArray());
        return value;
    }

    static Long id(JsonNode value) {
        // 正の整数として表現できるIDのみを採用します。
        return value.isIntegralNumber() && value.canConvertToLong() && value.asLong() > 0 ? value.asLong() : null;
    }

    static String text(JsonNode node, String key) {
        // 欠損値を表示用のハイフンに置き換えず保持します。
        JsonNode value = node.path(key);
        return value.isString() && !value.asString().isBlank() ? value.asString().strip() : null;
    }

    static void require(boolean valid) {
        // 不正な応答の本文や選手情報を例外に含めないようにします。
        if (!valid) {
            throw new Failure("JSON構造または取得件数の不整合");
        }
    }
}
