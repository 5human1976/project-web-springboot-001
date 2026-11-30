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
import java.util.HashMap;
import java.util.LinkedHashMap;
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
 * 2025年の形式に従って確認済み勝数を集計し、欠損・矛盾がない場合だけ勝者を確定します。
 *
 * 【作成日】2026-11-29
 * 【最終更新日】2026-11-30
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
            // 同一シリーズ内の重複とは区別して、複数シリーズに出現する試合IDを調べます。
            Map<Long, Set<String>> gameOwners = new HashMap<>();
            for (JsonNode entry : root.path("series")) {
                String owner = MlbJsonUtils.getProfileText(entry.path("series").path("id"));
                for (JsonNode game : entry.path("games")) {
                    Long pk = positiveId(game.path("gamePk"));
                    if (pk != null) {
                        gameOwners.computeIfAbsent(pk, key -> new HashSet<>()).add(owner);
                    }
                }
            }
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
                Map<Long, JsonNode> uniqueGames = new LinkedHashMap<>();
                Set<Long> ambiguousGames = new HashSet<>();
                Set<String> leagues = new HashSet<>();
                Set<String> descriptions = new java.util.TreeSet<>();
                for (JsonNode game : entry.path("games")) {
                    Long pk = positiveId(game.path("gamePk"));
                    if (!game.isObject() || pk == null) {
                        throw new IOException("MLB APIの試合IDが不正です。");
                    }

                    // 完全一致の重複は1件にまとめ、内容の違う重複と別シリーズの重複は集計から除外します。
                    JsonNode previous = uniqueGames.putIfAbsent(pk, game);
                    if ((previous != null && !previous.equals(game)) || gameOwners.get(pk).size() > 1) {
                        ambiguousGames.add(pk);
                    }
                }
                boolean metadataUncertain = false;
                for (Map.Entry<Long, JsonNode> item : uniqueGames.entrySet()) {
                    long pk = item.getKey();
                    JsonNode game = item.getValue();
                    // 試合側にも年度やラウンドがある場合は、シリーズ情報との食い違いを記録します。
                    if ((game.has("gameType") && !type.equals(game.path("gameType").asString()))
                            || (game.has("season") && !String.valueOf(season).equals(game.path("season").asString()))) {
                        metadataUncertain = true;
                    }
                    String description = MlbJsonUtils.getProfileText(game.path("seriesDescription"));
                    descriptions.add(description);
                    leagues.add(leagueCode(type, description));
                    MlbPostseasonGame parsed = parseGame(game, pk);
                    games.add(parsed);
                    addTeam(teams, parsed.getAwayTeamId(), parsed.getAwayTeamName());
                    addTeam(teams, parsed.getHomeTeamId(), parsed.getHomeTeamName());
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
                // 表示順を維持したまま、試合ごとの根拠と2025年の形式から勝敗を集計します。
                result.add(summarize(season, id, type, league,
                        descriptions.isEmpty() ? "-" : String.join(" / ", descriptions),
                        team1, team1 == null ? "-" : teams.get(team1),
                        team2, team2 == null ? "-" : teams.get(team2), games, ambiguousGames,
                        metadataUncertain || teams.size() != 2));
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
                MlbJsonUtils.getBattingStat(home, "score"),
                booleanValue(away.path("isWinner")), booleanValue(home.path("isWinner")),
                isCompleted(game.path("status")), MlbJsonUtils.getBattingStat(game, "gamesInSeries"));
    }

    private Boolean booleanValue(JsonNode value) {
        // JSON booleanだけを受け入れ、欠損・null・文字列・数値をfalseに変換しないようにします。
        return value.isBoolean() ? value.asBoolean() : null;
    }

    private boolean isCompleted(JsonNode status) {
        // 2025年の実APIで確認した終了状態が各項目で一致する試合だけを終了済みとします。
        return "Final".equals(status.path("abstractGameState").asString())
                && "Final".equals(status.path("detailedState").asString())
                && "F".equals(status.path("codedGameState").asString())
                && "F".equals(status.path("statusCode").asString());
    }

    private MlbPostseasonSeries summarize(int season, String id, String type, String league, String description,
            Long team1, String name1, Long team2, String name2, List<MlbPostseasonGame> games,
            Set<Long> ambiguousGames, boolean metadataUncertain) {
        // 2025年だけにラウンド別の必要勝数を適用し、未対応の年度やラウンドは未確定とします。
        int requiredWins = season != 2025 ? 0 : switch (type) {
            case "F" -> 2;
            case "D" -> 3;
            case "L", "W" -> 4;
            default -> 0;
        };
        int maximumGames = requiredWins * 2 - 1;
        boolean uncertain = metadataUncertain || requiredWins == 0 || games.isEmpty()
                || games.size() > maximumGames || "-".equals(name1) || "-".equals(name2);
        int wins1 = 0;
        int wins2 = 0;
        for (int index = 0; index < games.size(); index++) {
            MlbPostseasonGame game = games.get(index);
            // 最大試合数と試合番号を確認し、欠落や形式の矛盾を勝者確定の根拠にしないようにします。
            if (!Integer.valueOf(maximumGames).equals(game.getGamesInSeries())
                    || !Integer.valueOf(index + 1).equals(game.getSeriesGameNumber())) {
                uncertain = true;
            }

            // 試合ID・終了状態・両チームID・勝者フラグ・得点の根拠がそろう試合だけを集計します。
            Long winner = confirmedGameWinner(game, team1, team2);
            if (ambiguousGames.contains(game.getGamePk()) || winner == null) {
                uncertain = true;
                continue;
            }
            if (winner.equals(team1)) {
                wins1++;
            } else {
                wins2++;
            }

            // 決着後の追加試合を検出し、正常な試合の勝数とシリーズ全体の矛盾を区別します。
            if (requiredWins > 0 && (wins1 >= requiredWins || wins2 >= requiredWins)
                    && index < games.size() - 1) {
                uncertain = true;
            }
        }

        // 不明・矛盾がなく、一方だけが必要勝数に到達した場合に勝者IDと名前を対応させます。
        Long winnerId = null;
        String winnerName = null;
        if (!uncertain && wins1 == requiredWins && wins2 < requiredWins) {
            winnerId = team1;
            winnerName = name1;
        } else if (!uncertain && wins2 == requiredWins && wins1 < requiredWins) {
            winnerId = team2;
            winnerName = name2;
        }
        return new MlbPostseasonSeries(season, id, type, league, description, team1, name1, team2, name2,
                games, wins1, wins2, winnerId, winnerName, uncertain);
    }

    private Long confirmedGameWinner(MlbPostseasonGame game, Long team1, Long team2) {
        // シリーズの2チームと一致しないIDや欠損ID、未終了の試合では勝者を推測しないようにします。
        Long away = game.getAwayTeamId();
        Long home = game.getHomeTeamId();
        if (!game.isCompleted() || away == null || home == null || away.equals(home)
                || team1 == null || team2 == null
                || !(Set.of(team1, team2).containsAll(List.of(away, home)))) {
            return null;
        }

        // 両方のフラグがbooleanで一方だけtrue、得点が非負かつフラグと一致する場合だけ採用します。
        Boolean awayWins = game.getAwayIsWinner();
        Boolean homeWins = game.getHomeIsWinner();
        Integer awayScore = game.getAwayScore();
        Integer homeScore = game.getHomeScore();
        if (awayWins == null || homeWins == null || awayWins.equals(homeWins)
                || awayScore == null || homeScore == null || awayScore < 0 || homeScore < 0
                || awayScore.equals(homeScore) || awayWins != (awayScore > homeScore)) {
            return null;
        }
        return awayWins ? away : home;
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
