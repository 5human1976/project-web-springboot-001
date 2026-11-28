package uechi;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 【ソースファイル名】
 * MlbPostseasonService.java
 *
 * 【概要】
 * MLBポストシーズンのシリーズと試合を取得するクラスです。
 * リーグ・ラウンド別の表示順と日本時間の日時を整えます。
 *
 * 【作成日】2026-11-29
 * 【最終更新日】2026-11-29
 *
 * @author masa
 * @version 1.0
 */
@Service
public class MlbPostseasonService {
    private static final ZoneId JST = ZoneId.of("Asia/Tokyo");
    private static final DateTimeFormatter JST_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private final HttpClient httpClient;
    private final JsonMapper jsonMapper;

    /**
     * 共有HTTPクライアントとJSON解析用オブジェクトを受け取ります。
     *
     * @param httpClient Springが管理するHTTPクライアント
     * @param jsonMapper JSON解析用オブジェクト
     */
    public MlbPostseasonService(HttpClient httpClient, JsonMapper jsonMapper) {
        // 注入されたオブジェクトを保持します。
        this.httpClient = httpClient;
        this.jsonMapper = jsonMapper;
    }

    /**
     * 指定年度のポストシーズンをリーグ・ラウンド順で返します。
     *
     * @param season 対象年度
     * @return シリーズ一覧。正常な空配列の場合は空リスト
     * @throws IllegalStateException 年度、通信、JSON構造または日時が不正な場合
     */
    public List<MlbPostseasonSeries> getPostseasonSeries(int season) {
        // 不正な年度の場合はAPI通信を行わずに通知します。
        if (season < 1876 || season > LocalDate.now(JST).getYear()) {
            throw new IllegalStateException("年度が不正です。");
        }
        try {
            // 共有クライアントでシリーズAPIへGETし、UTF-8で取得します。
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create("https://statsapi.mlb.com/api/v1/schedule/postseason/series?season="
                            + season + "&sportId=1"))
                    .timeout(Duration.ofSeconds(20)).GET().build();
            HttpResponse<String> response = httpClient.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                throw new IOException("MLB APIのHTTPステータス: " + response.statusCode());
            }

            // 正常な空配列と、必須配列がないレスポンスを区別します。
            JsonNode root = jsonMapper.readTree(response.body());
            if (root == null || !root.path("series").isArray()) {
                throw new IOException("MLB APIのseries配列がありません。");
            }
            List<MlbPostseasonSeries> result = new ArrayList<>();
            Set<String> seriesIds = new HashSet<>();
            for (JsonNode entry : root.path("series")) {
                JsonNode meta = entry.path("series");
                String id = MlbJsonUtils.getProfileText(meta.path("id"));
                String type = MlbJsonUtils.getProfileText(meta.path("gameType"));
                if (!meta.isObject() || "-".equals(id) || "-".equals(type)
                        || !entry.path("games").isArray() || !seriesIds.add(id)) {
                    throw new IOException("MLB APIのシリーズ情報の構造が不正です。");
                }

                // 試合IDを検証し、同じシリーズに含まれる試合を解析します。
                List<MlbPostseasonGame> games = new ArrayList<>();
                Map<Long, String> teams = new TreeMap<>();
                Set<Long> gameIds = new HashSet<>();
                Set<String> leagues = new HashSet<>();
                Set<String> descriptions = new java.util.TreeSet<>();
                for (JsonNode game : entry.path("games")) {
                    Long pk = positiveId(game.path("gamePk"));
                    if (!game.isObject() || pk == null || !gameIds.add(pk)) {
                        throw new IOException("MLB APIの試合IDが不正です。");
                    }
                    String description = MlbJsonUtils.getProfileText(game.path("seriesDescription"));
                    descriptions.add(description);
                    leagues.add(leagueCode(type, description));
                    MlbPostseasonGame parsed = parseGame(game, pk);
                    games.add(parsed);
                    addTeam(teams, parsed.getAwayTeamId(), parsed.getAwayTeamName());
                    addTeam(teams, parsed.getHomeTeamId(), parsed.getHomeTeamName());
                }
                if (teams.size() > 2) {
                    throw new IOException("MLB APIのシリーズに3チーム以上が含まれています。");
                }

                // 試合番号を優先し、欠損時は日時とIDを使って安定した順序にします。
                games.sort(Comparator.comparing(MlbPostseasonGame::getSeriesGameNumber,
                        Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(MlbPostseasonGame::getGameDate)
                        .thenComparingLong(MlbPostseasonGame::getGamePk));
                List<Long> ids = new ArrayList<>(teams.keySet());
                Long team1 = ids.isEmpty() ? null : ids.get(0);
                Long team2 = ids.size() < 2 ? null : ids.get(1);
                String league = "W".equals(type) ? "WS"
                        : leagues.size() == 1 ? leagues.iterator().next() : "UNKNOWN";
                result.add(new MlbPostseasonSeries(season, id, type, league,
                        descriptions.isEmpty() ? "-" : String.join(" / ", descriptions),
                        team1, team1 == null ? "-" : teams.get(team1),
                        team2, team2 == null ? "-" : teams.get(team2), games));
            }

            // ALのWC・DS・CS、NLのWC・DS・CS、WS、分類不明の順に並べます。
            result.sort(Comparator.comparingInt((MlbPostseasonSeries s) -> leagueOrder(s.getLeagueCode()))
                    .thenComparingInt(s -> roundOrder(s.getGameType()))
                    .thenComparing(MlbPostseasonSeries::getApiSeriesId));
            return List.copyOf(result);
        } catch (InterruptedException e) {
            // 割り込み状態を復元して取得失敗を通知します。
            Thread.currentThread().interrupt();
            throw new IllegalStateException("MLB APIへの通信が中断されました。", e);
        } catch (IOException | JacksonException | DateTimeException e) {
            // 通信、JSON解析、日時変換の失敗を既存と同じ例外形式で通知します。
            throw new IllegalStateException("MLBポストシーズン情報の取得に失敗しました。", e);
        }
    }

    private MlbPostseasonGame parseGame(JsonNode game, long pk) {
        // UTC開始日時を既存画面と同じ日本時間の形式へ変換します。
        String date = MlbJsonUtils.getProfileText(game.path("gameDate"));
        String jst = "-".equals(date) ? "-" : Instant.parse(date).atZone(JST).format(JST_FORMAT);
        JsonNode away = game.path("teams").path("away");
        JsonNode home = game.path("teams").path("home");
        Integer number = MlbJsonUtils.getBattingStat(game, "seriesGameNumber");
        // 得点0を保持し、欠損値や不正型はnullとして扱います。
        return new MlbPostseasonGame(pk, number != null && number > 0 ? number : null, date, jst,
                MlbJsonUtils.getProfileText(game.path("status").path("detailedState")),
                positiveId(away.path("team").path("id")),
                MlbJsonUtils.getProfileText(away.path("team").path("name")),
                MlbJsonUtils.getBattingStat(away, "score"),
                positiveId(home.path("team").path("id")),
                MlbJsonUtils.getProfileText(home.path("team").path("name")),
                MlbJsonUtils.getBattingStat(home, "score"));
    }

    private Long positiveId(JsonNode node) {
        // 正の整数IDだけを保持し、欠損値や範囲外はnullとして扱います。
        return node.isIntegralNumber() && node.canConvertToLong() && node.asLong() > 0 ? node.asLong() : null;
    }

    private void addTeam(Map<Long, String> teams, Long id, String name) {
        // チームIDで同一チームをまとめ、取得できた名前を優先します。
        if (id != null && (!teams.containsKey(id) || "-".equals(teams.get(id)))) {
            teams.put(id, name);
        }
    }

    private String leagueCode(String type, String description) {
        // 説明のAL・NLだけを判定材料とし、不明な場合は推測しません。
        if ("W".equals(type)) {
            return "WS";
        }
        if (description.startsWith("AL ")) {
            return "AL";
        }
        if (description.startsWith("NL ")) {
            return "NL";
        }
        return "UNKNOWN";
    }

    private int leagueOrder(String league) {
        // 表示するリーグの順序を返します。
        return switch (league) {
            case "AL" -> 0;
            case "NL" -> 1;
            case "WS" -> 2;
            default -> 3;
        };
    }

    private int roundOrder(String type) {
        // 表示するラウンドの順序を返します。
        return switch (type) {
            case "F" -> 0;
            case "D" -> 1;
            case "L" -> 2;
            case "W" -> 3;
            default -> 4;
        };
    }
}
