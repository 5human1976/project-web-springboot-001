package uechi;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Service;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 【ソースファイル名】
 * MlbTeamService.java
 *
 * 【概要】
 * MLB Stats APIからチーム基本情報と年度別ロスターを取得するクラスです。
 * JSONを解析し、チーム詳細画面の表示用データを返します。
 *
 * 【作成日】2026-11-28
 * 【最終更新日】2026-11-29
 *
 * @author masa
 * @version 1.0
 */
@Service
public class MlbTeamService {

    // チーム基本情報と年度別ロスターの取得先を定義します。
    private static final String TEAM_URL = "https://statsapi.mlb.com/api/v1/teams/";

    // MLB全球団の一覧を取得するAPIのURLを定義します。
    private static final String TEAMS_URL = "https://statsapi.mlb.com/api/v1/teams?sportId=1";

    // 年度の検証に使用する日本のタイムゾーンを定義します。
    private static final ZoneId JST = ZoneId.of("Asia/Tokyo");

    // Springが管理する共通のHTTPクライアントを保持します。
    private final HttpClient httpClient;

    // Springが用意するJSON解析用オブジェクトを保持します。
    private final JsonMapper jsonMapper;

    /**
     * チーム情報の解析に使用するJSON解析用オブジェクトを受け取ります。
     *
     * @param httpClient Springが注入する共通のHTTPクライアント
     * @param jsonMapper Springが注入するJSON解析用オブジェクト
     */
    public MlbTeamService(HttpClient httpClient, JsonMapper jsonMapper) {
        // 注入されたHTTPクライアントとJSON解析用オブジェクトを設定します。
        this.httpClient = httpClient;
        this.jsonMapper = jsonMapper;
    }

    /**
     * MLB球団の基本情報を取得し、球団正式名称とIDの昇順で返します。
     * 完全一致の重複は除外し、同じIDに異なる情報がある応答は取得失敗として扱います。
     *
     * @return MLB球団情報。APIが空配列を返した場合は空リスト
     * @throws IllegalStateException API通信、JSON構造、必須識別情報が不正な場合
     */
    public List<MlbTeamSummary> getTeams() {
        try {
            // MLB全球団情報を20秒のタイムアウト付きGETで取得します。
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(TEAMS_URL))
                    .timeout(Duration.ofSeconds(20)).GET().build();
            HttpResponse<String> response = httpClient.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

            // HTTP 200以外の応答を取得失敗として扱います。
            if (response.statusCode() != 200) {
                throw new IOException("MLB APIのHTTPステータス: " + response.statusCode());
            }

            // 応答JSONのルートとteams配列を確認します。
            JsonNode root = jsonMapper.readTree(response.body());
            if (root == null || !root.isObject() || !root.path("teams").isArray()) {
                throw new IOException("MLB APIのteams配列がありません。");
            }

            // 球団IDごとに最初の情報を保持し、完全一致重複のみを許可します。
            Map<Long, MlbTeamSummary> teamsById = new LinkedHashMap<>();
            for (JsonNode team : root.path("teams")) {
                // 球団識別情報を検証し、任意項目を含む一覧Modelへ変換します。
                MlbTeamSummary summary = parseTeam(team);
                MlbTeamSummary previous = teamsById.putIfAbsent(summary.getTeamId(), summary);
                if (previous != null && !previous.hasSameValues(summary)) {
                    throw new IOException("同じ球団IDに異なる情報があります: " + summary.getTeamId());
                }
            }

            // 球団正式名称で並べ、同名の場合はIDで順序を確定します。
            List<MlbTeamSummary> teams = new ArrayList<>(teamsById.values());
            teams.sort(Comparator.comparing(MlbTeamSummary::getName)
                    .thenComparingLong(MlbTeamSummary::getTeamId));
            return teams;
        } catch (InterruptedException e) {
            // 中断状態を復元し、呼び出し元へ取得失敗を通知します。
            Thread.currentThread().interrupt();
            throw new IllegalStateException("MLB APIへの通信が中断されました。", e);
        } catch (IOException | JacksonException e) {
            // 通信、JSON構造、必須識別情報の失敗を既存の例外形式で通知します。
            throw new IllegalStateException("MLB球団一覧の取得に失敗しました。", e);
        }
    }

    private MlbTeamSummary parseTeam(JsonNode team) throws IOException {
        // 球団IDを正のlongとして読み取り、欠損・不正型・範囲外を拒否します。
        JsonNode teamIdNode = team.path("id");
        if (!teamIdNode.isIntegralNumber() || !teamIdNode.canConvertToLong() || teamIdNode.asLong() <= 0) {
            throw new IOException("球団IDが不正です。");
        }

        // リーグIDと地区IDを正のintとして読み取り、分類に必要な識別情報を検証します。
        int leagueId = requirePositiveInt(team.path("league").path("id"), "リーグID");
        int divisionId = requirePositiveInt(team.path("division").path("id"), "地区ID");

        // 欠損した任意文字列は既存の表示規則に合わせてハイフンにします。
        String name = MlbJsonUtils.getProfileText(team.path("name"));
        String teamName = MlbJsonUtils.getProfileText(team.path("teamName"));
        String shortName = MlbJsonUtils.getProfileText(team.path("shortName"));
        String abbreviation = MlbJsonUtils.getProfileText(team.path("abbreviation"));
        String leagueName = MlbJsonUtils.getProfileText(team.path("league").path("name"));
        String divisionName = MlbJsonUtils.getProfileText(team.path("division").path("name"));
        String venueName = MlbJsonUtils.getProfileText(team.path("venue").path("name"));
        String locationName = MlbJsonUtils.getProfileText(team.path("locationName"));

        // 有効な整数年度だけを保持し、活動状態はJSON booleanだけを採用します。
        Integer season = readSeason(team.path("season"));
        Boolean active = team.path("active").isBoolean() ? team.path("active").asBoolean() : null;

        // 取得した値をチーム一覧用Modelとして返します。
        return new MlbTeamSummary(teamIdNode.asLong(), name, teamName, shortName, abbreviation,
                leagueId, leagueName, divisionId, divisionName, venueName, locationName, season, active);
    }

    private int requirePositiveInt(JsonNode value, String fieldName) throws IOException {
        // 必須IDを正のintとして取得し、不正な値はAPI構造エラーにします。
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.asInt() <= 0) {
            throw new IOException(fieldName + "が不正です。");
        }
        return value.asInt();
    }

    private Integer readSeason(JsonNode value) {
        // 1876年以降のint年度だけを保持し、それ以外は未取得として扱います。
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.asInt() < 1876) {
            return null;
        }
        return value.asInt();
    }

    /**
     * チームIDに対応する基本情報を返します。
     *
     * @param teamId 正のチーム識別ID
     * @return チーム詳細画面に表示する基本情報
     * @throws IllegalStateException IDが不正、対象が存在しない、または取得に失敗した場合
     */
    public MlbTeamProfile getTeamProfile(long teamId) {
        // 正のチームIDであることを通信前に確認します。
        if (teamId <= 0) {
            throw new IllegalStateException("チームIDが不正です。");
        }
        try {
            // チーム基本情報を20秒のタイムアウト付きGETで取得します。
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(TEAM_URL + teamId))
                    .timeout(Duration.ofSeconds(20)).GET().build();
            HttpResponse<String> response = httpClient.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            // HTTPエラーと、対象チームが存在しないレスポンスを取得失敗として処理します。
            if (response.statusCode() != 200) {
                throw new IOException("MLB APIのHTTPステータス: " + response.statusCode());
            }
            JsonNode root = jsonMapper.readTree(response.body());
            if (root == null || !root.path("teams").isArray() || root.path("teams").isEmpty()) {
                throw new IOException("対象チームがありません。");
            }
            JsonNode team = root.path("teams").get(0);
            JsonNode id = team.path("id");
            if (!id.isIntegralNumber() || !id.canConvertToLong() || id.asLong() != teamId) {
                throw new IOException("チームIDが一致しません。");
            }
            // 欠損した文字列をハイフンに補完し、画面用の基本情報を作成します。
            return new MlbTeamProfile(teamId, MlbJsonUtils.getProfileText(team.path("name")),
                    MlbJsonUtils.getProfileText(team.path("abbreviation")), MlbJsonUtils.getProfileText(team.path("league").path("name")),
                    MlbJsonUtils.getProfileText(team.path("division").path("name")), MlbJsonUtils.getProfileText(team.path("venue").path("name")));
        } catch (InterruptedException e) {
            // 中断状態を復元し、呼び出し元へ取得失敗を通知します。
            Thread.currentThread().interrupt();
            throw new IllegalStateException("MLB APIへの通信が中断されました。", e);
        } catch (IOException | JacksonException e) {
            // 通信とJSON解析の失敗を既存の例外形式で通知します。
            throw new IllegalStateException("チーム基本情報の取得に失敗しました。", e);
        }
    }

    /**
     * 指定年度のfullSeasonロスターを選手名の昇順で返します。
     *
     * @param teamId 正のチーム識別ID
     * @param season 1876年から日本時間の現在年までの年度
     * @return 重複した選手IDを除いた選手一覧。該当者がいない場合は空リスト
     * @throws IllegalStateException IDや年度が不正、または取得に失敗した場合
     */
    public List<MlbTeamRosterPlayer> getTeamRoster(long teamId, int season) {
        // 極端な年度や未来年、不正なチームIDでの通信を防止します。
        if (teamId <= 0 || season < 1876 || season > LocalDate.now(JST).getYear()) {
            throw new IllegalStateException("チームIDまたは年度が不正です。");
        }
        try {
            // 指定年度のシーズン全体のロスターをGETで取得します。
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(TEAM_URL + teamId + "/roster?rosterType=fullSeason&season=" + season))
                    .timeout(Duration.ofSeconds(20)).GET().build();
            HttpResponse<String> response = httpClient.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            // HTTPエラーや配列の欠損を、正常な0件と区別します。
            if (response.statusCode() != 200) {
                throw new IOException("MLB APIのHTTPステータス: " + response.statusCode());
            }
            JsonNode root = jsonMapper.readTree(response.body());
            if (root == null || !root.path("roster").isArray()) {
                throw new IOException("MLB APIのroster配列がありません。");
            }
            List<MlbTeamRosterPlayer> players = new ArrayList<>();
            Set<Long> playerIds = new HashSet<>();
            for (JsonNode entry : root.path("roster")) {
                // IDが不明でも名前があれば保持し、情報のない行だけ除外します。
                JsonNode id = entry.path("person").path("id");
                Long playerId = id.isIntegralNumber() && id.canConvertToLong() && id.asLong() > 0
                        ? id.asLong() : null;
                String name = MlbJsonUtils.getProfileText(entry.path("person").path("fullName"));
                if (playerId == null && "-".equals(name)) {
                    continue;
                }
                // 有効な選手IDが重複する行を除外します。
                if (playerId != null && !playerIds.add(playerId)) {
                    continue;
                }
                players.add(new MlbTeamRosterPlayer(playerId, name,
                        MlbJsonUtils.getProfileText(entry.path("jerseyNumber")),
                        MlbJsonUtils.getProfileText(entry.path("position").path("name"))));
            }
            // APIの返却順に依存せず、選手名の昇順に並べて返します。
            players.sort(Comparator.comparing(MlbTeamRosterPlayer::getPlayerName));
            return players;
        } catch (InterruptedException e) {
            // 中断状態を復元し、呼び出し元へ取得失敗を通知します。
            Thread.currentThread().interrupt();
            throw new IllegalStateException("MLB APIへの通信が中断されました。", e);
        } catch (IOException | JacksonException e) {
            // 通信とJSON解析の失敗を既存の例外形式で通知します。
            throw new IllegalStateException("年度別選手一覧の取得に失敗しました。", e);
        }
    }
}
