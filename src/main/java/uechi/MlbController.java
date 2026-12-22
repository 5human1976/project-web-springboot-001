package uechi;

import uechi.assets.AssetReference;
import uechi.assets.MlbAssetModelAssembler;
import uechi.comparisons.hitting.MlbHittingComparisonNavigation;
import uechi.comparisons.pitching.MlbPitchingComparisonNavigation;
import uechi.players.MlbPlayerListNavigation;
import uechi.rankings.hitting.MlbHittingRankingCache;
import uechi.rankings.hitting.MlbHittingRankingNavigation;
import uechi.rankings.pitching.MlbPitchingRankingCache;
import uechi.rankings.pitching.MlbPitchingRankingNavigation;

import jakarta.servlet.http.HttpServletRequest;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerMapping;

/**
 * 【ソースファイル名】
 * MlbController.java
 *
 * 【概要】
 * /mlbへのGETリクエストに対してMLB試合情報の画面を表示するクラスです。
 * 対象日の試合一覧や指定された試合の詳細情報を取得し、Thymeleafの画面に渡します。
 * 選手詳細画面にはプロフィールと選手一覧・チーム詳細・試合詳細への復帰情報を渡します。
 * チーム一覧画面ではリーグ・地区の初期条件を検証し、球団情報を6地区へ分類して渡します。
 * 順位表画面では指定年度を検証し、年度別の地区順位と年度の選択肢を渡します。
 * ポストシーズン画面では対応年度を検証してトーナメントの表示情報を渡し、詳細画面との往復で選択年度を保持します。
 *
 * 【作成日】2026-10-21
 * 【最終更新日】2026-12-23
 *
 * @author masa
 * @version 1.0
 */
@Controller
public class MlbController {

    private static final int DEFAULT_POSTSEASON_SEASON = 2025;
    private static final String PLAYER_DETAIL_PATH = "/mlb/player/{playerId}";

    // チーム一覧の検索条件として受け付ける値を定義します。
    private static final Set<String> TEAM_LEAGUE_FILTERS = Set.of("all", "AL", "NL");
    private static final Set<String> TEAM_DIVISION_FILTERS = Set.of("all", "west", "central", "east");
    private static final List<TeamDivisionDefinition> TEAM_DIVISION_ORDER = List.of(
            new TeamDivisionDefinition("AL", "American League", "west", "西", 103, 200),
            new TeamDivisionDefinition("AL", "American League", "central", "中", 103, 202),
            new TeamDivisionDefinition("AL", "American League", "east", "東", 103, 201),
            new TeamDivisionDefinition("NL", "National League", "west", "西", 104, 203),
            new TeamDivisionDefinition("NL", "National League", "central", "中", 104, 205),
            new TeamDivisionDefinition("NL", "National League", "east", "東", 104, 204));

    // application.propertiesで設定するリーグ・地区の初期条件を保持します。
    @Value("${mlb.teams.default-league:all}")
    private String defaultTeamLeague;

    @Value("${mlb.teams.default-division:all}")
    private String defaultTeamDivision;

    // MLB試合情報の取得を担当するServiceを保持します。
    private final MlbGameService mlbGameService;

    // 順位表の取得を担当するServiceを保持します。
    private final MlbStandingsService mlbStandingsService;

    // チーム基本情報と年度別ロスターの取得を担当するServiceを保持します。
    private final MlbTeamService mlbTeamService;

    // 選手プロフィールと年度別成績の取得を担当するServiceを保持します。
    private final MlbPlayerService mlbPlayerService;

    // ポストシーズンの取得を担当するServiceを保持します。
    private final MlbPostseasonService mlbPostseasonService;

    // MLB・リーグ・球団ロゴの参照情報を組み立てるAssemblerを保持します。
    private final MlbAssetModelAssembler mlbAssetModelAssembler;

    // 年度別の球団情報が残っている場合だけ、追加通信なしで復帰条件の照合に使用します。
    @Autowired(required = false)
    private MlbHittingRankingCache hittingCache;

    // 投手ランキングの復帰条件は投手の年度別球団情報で照合します。
    @Autowired(required = false)
    private MlbPitchingRankingCache pitchingCache;

    /**
     * 試合情報の取得に使用するServiceを受け取ります。
     *
     * @param mlbGameService Springが注入する試合情報のService
     * @param mlbStandingsService Springが注入する順位表のService
     * @param mlbTeamService Springが注入するチーム情報のService
     * @param mlbPlayerService Springが注入する選手情報のService
     * @param mlbPostseasonService Springが注入するポストシーズンのService
     * @param mlbAssetModelAssembler Springが注入する共通画像参照Assembler
     */
    public MlbController(MlbGameService mlbGameService, MlbStandingsService mlbStandingsService,
            MlbTeamService mlbTeamService, MlbPlayerService mlbPlayerService,
            MlbPostseasonService mlbPostseasonService, MlbAssetModelAssembler mlbAssetModelAssembler) {
        // Springから渡されたServiceをフィールドに設定します。
        this.mlbGameService = mlbGameService;
        this.mlbStandingsService = mlbStandingsService;
        this.mlbTeamService = mlbTeamService;
        this.mlbPlayerService = mlbPlayerService;
        this.mlbPostseasonService = mlbPostseasonService;
        this.mlbAssetModelAssembler = mlbAssetModelAssembler;
    }

    /**
     * 共通ヘッダーで使用するMLBロゴ参照情報を各画面のModelへ設定します。
     * ロゴの選択やファイル検証は画像Assemblerへ委譲します。
     *
     * @return 共通ヘッダーに表示するMLBロゴ参照情報
     */
    @ModelAttribute("mlbLogo")
    public AssetReference mlbLogo() {
        // 全Controller画面から共通ヘッダー用ロゴ参照を取得できるようにします。
        return mlbAssetModelAssembler.mlbLogo();
    }

    @ModelAttribute
    void preparePlayerListReturn(HttpServletRequest request, Model model) {
        // 選手の取得成否にかかわらず、遷移元ごとに独立した復帰条件を準備します。
        if (!PLAYER_DETAIL_PATH.equals(request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE))) {
            return;
        }
        // 投手比較を含む遷移元の重複を拒否し、選手取得前に復帰条件を確定します。
        String[] sources = request.getParameterValues("from");
        if (sources != null && java.util.Arrays.asList(sources).contains("pitchingComparison")) {
            if (sources.length != 1) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
            }
            var path = (Map<?, ?>) request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
            model.addAttribute("pitchingComparisonReturn", MlbPitchingComparisonNavigation.returnUrl(
                    request.getParameterMap(), (String) path.get("playerId")));
            return;
        }
        if ("hittingComparison".equals(request.getParameter("from"))) {
            // 詳細取得に失敗しても比較対象の並びと年度を復元できるようにします。
            var path = (Map<?, ?>) request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
            String id = (String) path.get("playerId");
            model.addAttribute("comparisonReturn", MlbHittingComparisonNavigation.returnUrl(request.getParameterMap(), id));
            return;
        }
        if ("pitching".equals(request.getParameter("from"))) {
            model.addAttribute("pitchingReturn", MlbPitchingRankingNavigation.returnUrl(request.getParameterMap(), pitchingCache));
            return;
        }
        if ("hitting".equals(request.getParameter("from"))) {
            model.addAttribute("hittingReturn", MlbHittingRankingNavigation.returnUrl(request.getParameterMap(), hittingCache));
            return;
        }
        if (!"players".equals(request.getParameter("from")) || request.getParameterValues("from").length != 1
                || request.getParameter("teamId") != null || request.getParameter("gamePk") != null) {
            return;
        }
        try {
            model.addAttribute("listReturn", MlbPlayerListNavigation.returnUrl(request.getParameterMap()));
        } catch (IllegalArgumentException ex) {
            // 不正な復帰条件を引き継がず、詳細の取得結果にかかわらず一覧への導線を維持します。
            model.addAttribute("listReturn", "/mlb/players");
            model.addAttribute("listWarning", "検索条件を復元できないため、選手一覧の初期画面に戻ります。");
        }
    }

    private void addLeagueLogos(Model model) {
        // ALとNLの代表ロゴをそれぞれ一度だけ取得し、見出しからリーグIDで参照できるようにします。
        Map<Integer, AssetReference> logos = new LinkedHashMap<>();
        logos.put(103, mlbAssetModelAssembler.leagueLogo(103));
        logos.put(104, mlbAssetModelAssembler.leagueLogo(104));
        model.addAttribute("leagueLogos", logos);
    }

    /**
     * MLB球団をリーグ・地区別に分類し、チーム一覧画面の表示情報を渡します。
     * 検索条件は画面内で利用できるよう保持し、一覧データ自体は絞り込みで削除しません。
     *
     * @param league リーグ条件。未指定・不正値は設定値またはallを使用
     * @param division 地区条件。未指定・不正値は設定値またはallを使用
     * @param model 画面へ渡すデータを保持するモデル
     * @return チーム一覧のビュー名
     */
    @GetMapping("/mlb/teams")
    public String teams(
            @RequestParam(name = "league", required = false) String league,
            @RequestParam(name = "division", required = false) String division,
            Model model) {
        // URL条件を優先し、不正なURL値と設定値はそれぞれ独立して標準値へ戻します。
        String selectedLeague = selectFilter(league, defaultTeamLeague, TEAM_LEAGUE_FILTERS, true);
        String selectedDivision = selectFilter(division, defaultTeamDivision, TEAM_DIVISION_FILTERS, false);
        model.addAttribute("selectedLeague", selectedLeague);
        model.addAttribute("selectedDivision", selectedDivision);

        try {
            // 球団一覧を一度だけ取得し、全件数・一貫した応答年度・地区グループを設定します。
            List<MlbTeamSummary> teams = mlbTeamService.getTeams();
            model.addAttribute("teamGroups", buildTeamGroups(teams));
            model.addAttribute("teamCount", teams.size());
            model.addAttribute("season", consistentTeamSeason(teams));

            // 球団がある場合だけリーグ見出しのロゴを設定します。
            if (!teams.isEmpty()) {
                addLeagueLogos(model);

                // 一覧の球団IDごとに代表ロゴを一度だけ取得し、各カードから参照できるようにします。
                Map<Long, AssetReference> teamLogos = new LinkedHashMap<>();
                for (MlbTeamSummary team : teams) {
                    teamLogos.computeIfAbsent(team.getTeamId(), mlbAssetModelAssembler::teamLogo);
                }
                model.addAttribute("teamLogos", teamLogos);
            }
        } catch (IllegalStateException e) {
            // API失敗時は条件を保持した空の表示構造と、明示的なエラーを返します。
            model.addAttribute("teamGroups", buildTeamGroups(List.of()));
            model.addAttribute("teamCount", 0);
            model.addAttribute("season", null);
            model.addAttribute("errorMessage", "MLB球団一覧の取得に失敗しました。");
        }

        // HTMLテンプレート実装工程で使用するビュー名を返します。
        return "mlb-teams";
    }

    private String selectFilter(String requested, String configured, Set<String> validValues, boolean uppercase) {
        // URL値が有効であれば設定値より優先して返します。
        String normalizedRequest = normalizeFilter(requested, uppercase);
        if (validValues.contains(normalizedRequest)) {
            return normalizedRequest;
        }

        // URL値が未指定または不正なら、独立に検証した設定値を返します。
        String normalizedSetting = normalizeFilter(configured, uppercase);
        return validValues.contains(normalizedSetting) ? normalizedSetting : "all";
    }

    private String normalizeFilter(String value, boolean uppercase) {
        // 空白を除去し、条件種別に応じて大文字または小文字へ統一します。
        if (value == null || value.isBlank()) {
            return "";
        }
        String normalized = value.strip();
        return uppercase ? normalized.toUpperCase(java.util.Locale.ROOT)
                : normalized.toLowerCase(java.util.Locale.ROOT);
    }

    private List<MlbTeamGroup> buildTeamGroups(List<MlbTeamSummary> teams) {
        // 6地区の規定順と分類不明用の球団リストを用意します。
        Map<String, List<MlbTeamSummary>> buckets = new LinkedHashMap<>();
        for (TeamDivisionDefinition definition : TEAM_DIVISION_ORDER) {
            buckets.put(definition.key(), new ArrayList<>());
        }
        List<MlbTeamSummary> unknownTeams = new ArrayList<>();

        // リーグIDと地区IDの組み合わせが既知のものだけを地区へ割り当てます。
        for (MlbTeamSummary team : teams) {
            TeamDivisionDefinition match = TEAM_DIVISION_ORDER.stream()
                    .filter(definition -> definition.leagueId() == team.getLeagueId()
                            && definition.divisionId() == team.getDivisionId())
                    .findFirst().orElse(null);
            if (match == null) {
                unknownTeams.add(team);
            } else {
                buckets.get(match.key()).add(team);
            }
        }

        // Serviceの返却順に依存しないよう、地区内を正式名称とIDの昇順にします。
        Comparator<MlbTeamSummary> teamOrder = Comparator.comparing(MlbTeamSummary::getName)
                .thenComparingLong(MlbTeamSummary::getTeamId);
        buckets.values().forEach(bucket -> bucket.sort(teamOrder));
        unknownTeams.sort(teamOrder);

        // 6地区を指定順に作成し、未知の分類がある場合だけ末尾へ追加します。
        List<MlbTeamGroup> groups = new ArrayList<>();
        for (TeamDivisionDefinition definition : TEAM_DIVISION_ORDER) {
            groups.add(new MlbTeamGroup(definition.leagueKey(), definition.leagueName(),
                    definition.divisionKey(), definition.divisionName(), definition.leagueId(),
                    definition.divisionId(), buckets.get(definition.key())));
        }
        if (!unknownTeams.isEmpty()) {
            groups.add(new MlbTeamGroup("unknown", "分類不明", "unknown", "分類不明",
                    null, null, unknownTeams));
        }
        return List.copyOf(groups);
    }

    private Integer consistentTeamSeason(List<MlbTeamSummary> teams) {
        // 空一覧または年度欠損がある場合は応答年度を特定しません。
        if (teams.isEmpty() || teams.getFirst().getSeason() == null) {
            return null;
        }
        Integer season = teams.getFirst().getSeason();

        // 全球団の年度が同じ場合だけ単一年度として返します。
        if (teams.stream().anyMatch(team -> !season.equals(team.getSeason()))) {
            return null;
        }
        return season;
    }

    private record TeamDivisionDefinition(String leagueKey, String leagueName, String divisionKey,
            String divisionName, int leagueId, int divisionId) {
        // リーグと地区IDの正しい組み合わせおよび表示順を保持します。
        private String key() {
            return leagueKey + ":" + divisionKey;
        }
    }

    /**
     * 対象日と試合の取得結果を画面に渡し、MLB試合情報のビュー名を返します。
     *
     * @param targetDate 指定された対象日。未指定の場合はnull
     * @param model 画面に渡すデータを保持するモデル
     * @return MLB試合情報のテンプレートを指定するビュー名
     */
    @GetMapping("/mlb")
    public String mlb(
            @RequestParam(name = "targetDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate targetDate,
            Model model) {
        // 受け取った対象日をモデルに設定し、入力欄と対象日の表示に使用します。
        model.addAttribute("targetDate", targetDate);

        // 日付が指定された場合だけServiceを呼び出し、初回表示時のAPI通信を回避します。
        if (targetDate != null) {
            try {
                // 日本時間で対象日に開始する試合一覧と件数をモデルに設定します。
                List<MlbGame> games = mlbGameService.getGames(targetDate);
                model.addAttribute("games", games);
                model.addAttribute("gameCount", games.size());
            } catch (IllegalStateException e) {
                // 取得に失敗した場合は画面に表示するメッセージを設定します。
                model.addAttribute("errorMessage", "MLB試合情報の取得に失敗しました。");
            }
        }

        // Thymeleafでtemplates/mlb.htmlを表示するためのビュー名を返します。
        return "mlb";
    }

    /**
     * 指定された試合の詳細情報と一覧へ戻るための対象日を画面に渡します。
     *
     * @param gamePk URLのパスに含まれるMLBの試合識別ID
     * @param from 戻り先の判定に使用する遷移元
     * @param postseasonSeason ポストシーズンの年度。未指定または不正な場合は無効
     * @param targetDate 一覧へ戻る際の検索対象日。未指定の場合はnull
     * @param model 画面に渡すデータを保持するモデル
     * @return 試合詳細のテンプレートを指定するビュー名
     */
    @GetMapping("/mlb/game/{gamePk}")
    public String detail(
            @PathVariable("gamePk") long gamePk,
            @RequestParam(name = "from", required = false) String from,
            @RequestParam(name = "postseasonSeason", required = false) String postseasonSeason,
            @RequestParam(name = "targetDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate targetDate,
            Model model) {
        // 一覧へ戻る際の対象日を、詳細取得の成否にかかわらず画面へ渡します。
        model.addAttribute("targetDate", targetDate);

        // 試合IDと検証済みの遷移元情報を、API取得前に画面へ渡します。
        model.addAttribute("gamePk", gamePk);
        preparePostseasonNavigation(from, postseasonSeason, model);

        try {
            // URLの試合IDをServiceへ渡し、取得した詳細情報をモデルに設定します。
            MlbGameDetail gameDetail = mlbGameService.getGameDetail(gamePk);
            model.addAttribute("gameDetail", gameDetail);
        } catch (IllegalStateException e) {
            // 取得に失敗した場合は試合IDとエラーメッセージを詳細画面へ渡します。
            model.addAttribute("gamePk", gamePk);
            model.addAttribute("errorMessage", "MLB試合詳細情報の取得に失敗しました。");
        }

        // Thymeleafでtemplates/mlb-detail.htmlを表示するためのビュー名を返します。
        return "mlb-detail";
    }

    /**
     * 選手プロフィールと年度別成績を表示し、遷移元に応じた戻り先を維持します。
     *
     * @param playerId URLのパスに含まれるMLBの選手識別ID
     * @param teamId 戻り先のチームID。未指定の場合はnull
     * @param season 遷移元で選択した年度。未指定の場合はnull
     * @param from 戻り先の判定に使用する遷移元。野手比較はhittingComparison、投手比較はpitchingComparison
     * @param league チーム一覧のリーグ絞り込み。from=teamsの場合に検証して保持
     * @param division チーム一覧の地区絞り込み。from=teamsの場合に検証して保持
     * @param postseasonSeason ポストシーズンの年度。未指定または不正な場合は無効
     * @param gamePk 戻り先の試合ID。未指定の場合はnull
     * @param targetDate 一覧へ戻る際の検索対象日。未指定の場合はnull
     * @param model 画面に渡すデータを保持するモデル
     * @return 選手詳細のテンプレートを指定するビュー名
     */
    @GetMapping(PLAYER_DETAIL_PATH)
    public String player(
            @PathVariable("playerId") long playerId,
            @RequestParam(name = "teamId", required = false) Long teamId,
            @RequestParam(name = "season", required = false) Integer season,
            @RequestParam(name = "from", required = false) String from,
            @RequestParam(name = "league", required = false) String league,
            @RequestParam(name = "division", required = false) String division,
            @RequestParam(name = "postseasonSeason", required = false) String postseasonSeason,
            @RequestParam(name = "gamePk", required = false) Long gamePk,
            @RequestParam(name = "targetDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate targetDate,
            Model model) {
        // 選手IDと戻り先のチームID、選択年度、遷移元、試合ID、検索対象日を画面へ渡します。
        model.addAttribute("playerId", playerId);
        model.addAttribute("teamId", teamId);
        model.addAttribute("season", season);
        preparePostseasonNavigation(from, postseasonSeason, model);
        prepareTeamListNavigation(from, league, division, model);
        model.addAttribute("gamePk", gamePk);
        model.addAttribute("targetDate", targetDate);

        try {
            // 選手IDでプロフィールを取得し、選手詳細画面に渡します。
            MlbPlayerProfile playerProfile = mlbPlayerService.getPlayerProfile(playerId);
            model.addAttribute("playerProfile", playerProfile);
        } catch (IllegalStateException e) {
            // 取得失敗を画面に表示し、設定済みの戻り先情報を保持します。
            model.addAttribute("errorMessage", "MLB選手プロフィールの取得に失敗しました。");
        }

        try {
            // プロフィールとは独立して年度別打撃成績を取得し、0件も正常結果として渡します。
            List<MlbPlayerHittingSeason> hittingSeasons =
                    mlbPlayerService.getPlayerHittingYearByYear(playerId);
            model.addAttribute("hittingSeasons", hittingSeasons);
            model.addAttribute("hittingStats", MlbPlayerStatsView.hitting(hittingSeasons));
        } catch (IllegalStateException e) {
            // 成績だけの取得失敗を表示し、プロフィールと戻り先情報を保持します。
            model.addAttribute("hittingErrorMessage", "年度別打撃成績の取得に失敗しました。");
        }


        try {
            // 年度別投手成績を独立して取得し、投手成績のない選手も正常結果として扱います。
            List<MlbPlayerPitchingSeason> pitchingSeasons =
                    mlbPlayerService.getPlayerPitchingYearByYear(playerId);
            model.addAttribute("pitchingSeasons", pitchingSeasons);
            model.addAttribute("pitchingStats", MlbPlayerStatsView.pitching(pitchingSeasons));
        } catch (IllegalStateException e) {
            // 投手成績だけの取得失敗を表示し、他の成績と戻り先情報を保持します。
            model.addAttribute("pitchingErrorMessage", "年度別投手成績の取得に失敗しました。");
        }


        // プロフィール、年度別成績、エラーメッセージを表示するビュー名を返します。
        return "mlb-player";
    }

    /**
     * チーム基本情報と指定年度の選手一覧、戻り先を画面に渡します。
     *
     * @param teamId URLのチーム識別ID
     * @param season 指定年度。未指定の場合は対象日または現在年を使用
     * @param from 戻り先の判定に使用する遷移元。順位表からの場合はstandings
     * @param league チーム一覧のリーグ絞り込み。from=teamsの場合に検証して保持
     * @param division チーム一覧の地区絞り込み。from=teamsの場合に検証して保持
     * @param postseasonSeason ポストシーズンの年度。ロスター年度とは独立して検証します。
     * @param gamePk 戻り先の試合ID
     * @param targetDate 一覧へ戻る際の検索対象日
     * @param model 画面に渡すモデル
     * @return チーム詳細のビュー名
     */
    @GetMapping("/mlb/team/{teamId}")
    public String team(
            @PathVariable("teamId") long teamId,
            @RequestParam(name = "season", required = false) String season,
            @RequestParam(name = "from", required = false) String from,
            @RequestParam(name = "league", required = false) String league,
            @RequestParam(name = "division", required = false) String division,
            @RequestParam(name = "postseasonSeason", required = false) String postseasonSeason,
            @RequestParam(name = "gamePk", required = false) Long gamePk,
            @RequestParam(name = "targetDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate targetDate,
            Model model) {
        // 取得の成否によらず戻り先と年度入力の値を保持します。
        int currentYear = LocalDate.now(ZoneId.of("Asia/Tokyo")).getYear();
        String selectedSeason = season != null ? season
                : String.valueOf(targetDate != null ? targetDate.getYear() : currentYear);
        model.addAttribute("teamId", teamId);
        model.addAttribute("gamePk", gamePk);
        model.addAttribute("targetDate", targetDate);
        model.addAttribute("season", selectedSeason);
        preparePostseasonNavigation(from, postseasonSeason, model);
        prepareTeamListNavigation(from, league, division, model);
        model.addAttribute("currentYear", currentYear);

        try {
            // ロスター取得とは独立してチーム基本情報を設定します。
            MlbTeamProfile profile = mlbTeamService.getTeamProfile(teamId);
            model.addAttribute("teamProfile", profile);

            // 基本情報に含まれる球団IDで、見出し用の代表ロゴだけを取得します。
            if (profile != null) {
                model.addAttribute("teamLogo", mlbAssetModelAssembler.teamLogo(profile.getTeamId()));
            }
        } catch (IllegalStateException e) {
            // 基本情報だけの取得失敗を表示します。
            model.addAttribute("errorMessage", "チーム基本情報の取得に失敗しました。");
        }

        try {
            // 明示された年度を優先し、整数の範囲を確認してから一覧を取得します。
            int year = Integer.parseInt(selectedSeason);
            if (year < 1876 || year > currentYear) {
                throw new NumberFormatException("年度が範囲外です。");
            }
            model.addAttribute("rosterPlayers", mlbTeamService.getTeamRoster(teamId, year));
        } catch (NumberFormatException e) {
            // 不正な入力を画面に表示し、プロフィールと戻り先を保持します。
            model.addAttribute("rosterErrorMessage", "年度は1876年から" + currentYear + "年までの整数で指定してください。");
        } catch (IllegalStateException e) {
            // ロスターのみ失敗した場合も取得済みのプロフィールを保持します。
            model.addAttribute("rosterErrorMessage", "年度別選手一覧の取得に失敗しました。");
        }

        // 基本情報と年度別選手一覧を表示するビュー名を返します。
        return "mlb-team";
    }


    /**
     * 指定年度を検証し、レギュラーシーズン順位表と年度の選択肢を画面に渡します。
     *
     * @param season 指定年度。未指定の場合は2025年を使用
     * @param model 画面に渡すデータを保持するモデル
     * @return 順位表のテンプレートを指定するビュー名
     */
    @GetMapping("/mlb/standings")
    public String standings(
            @RequestParam(name = "season", required = false) Integer season,
            Model model) {
        // 未指定時は2025年を選択し、日本時間の現在年と年度の選択肢を画面に渡します。
        int selectedSeason = season != null ? season : 2025;
        int currentYear = prepareStandingsModel(selectedSeason, model);

        // 選択可能な範囲を確認し、不正な年度ではAPIを呼び出さず入力エラーを表示します。
        if (selectedSeason < 2000 || selectedSeason > currentYear) {
            model.addAttribute("errorMessage", "年度は2000年から" + currentYear + "年までの整数で指定してください。");
            return "mlb-standings";
        }

        try {
            // 選択年度のAL・NLの地区別順位表を取得し、空結果も正常な結果として設定します。
            List<MlbStandingDivision> divisions = mlbStandingsService.getStandings(selectedSeason);
            model.addAttribute("divisions", divisions);

            // 順位表のリーグ見出しにロゴを設定します。
            addLeagueLogos(model);

            // 地区をまたいで同じ球団IDが現れても代表ロゴの参照は一度にします。
            Map<Long, AssetReference> teamLogos = new LinkedHashMap<>();
            for (MlbStandingDivision division : divisions) {
                for (MlbStandingTeam team : division.getTeams()) {
                    teamLogos.computeIfAbsent(team.getTeamId(), mlbAssetModelAssembler::teamLogo);
                }
            }
            model.addAttribute("teamLogos", teamLogos);
        } catch (IllegalStateException e) {
            // 取得失敗時も戻るリンクを利用できるよう、同じ画面でエラーを表示します。
            model.addAttribute("errorMessage", "MLBレギュラーシーズン順位情報の取得に失敗しました。");
        }
        // レギュラーシーズン順位表のビュー名を返します。
        return "mlb-standings";
    }

    /**
     * 指定された対応年度のポストシーズン一覧と年度の選択肢を画面へ渡します。
     *
     * @param season 指定年度。未指定の場合は2025年を使用
     * @param model 画面に渡すデータを保持するモデル
     * @return ポストシーズン一覧のビュー名
     */
    @GetMapping("/mlb/postseason")
    public String postseason(
            @RequestParam(name = "season", required = false) String season,
            Model model) {
        // 対応年度の定義から選択肢を取得し、不正入力時も再選択できる初期値を設定します。
        model.addAttribute("seasonOptions", MlbPostseasonRules.supportedSeasons());
        model.addAttribute("season", DEFAULT_POSTSEASON_SEASON);
        int selectedSeason;
        try {
            // 未指定だけを初期年度にし、空文字や範囲外の整数、未対応年度を拒否します。
            selectedSeason = season == null ? DEFAULT_POSTSEASON_SEASON : Integer.parseInt(season);
            if (!MlbPostseasonRules.supports(selectedSeason)) {
                throw new NumberFormatException("未対応の年度です。");
            }
        } catch (NumberFormatException e) {
            // 不正入力を有効年度に読み替えて取得せず、フォームと入力エラーを表示します。
            model.addAttribute("errorMessage", "対応している年度を選択してください。");
            return "mlb-postseason";
        }

        // 検証済みの年度を設定し、取得失敗時にも選択状態を保持します。
        model.addAttribute("season", selectedSeason);
        try {
            // 取得済みシリーズ一覧と、集計結果に基づくトーナメントの配置を画面へ渡します。
            List<MlbPostseasonSeries> series = mlbPostseasonService.getPostseasonSeries(selectedSeason);
            model.addAttribute("series", series);
            var bracket = MlbPostseasonBracketBuilder.build(selectedSeason, series);
            model.addAttribute("bracket", bracket);

            // トーナメント表にカードがある場合だけリーグ見出しのロゴを設定します。
            if (!bracket.cards().isEmpty()) {
                addLeagueLogos(model);
            }
        } catch (IllegalStateException e) {
            // 取得失敗時も同じ画面にエラーメッセージと戻るリンクを表示します。
            model.addAttribute("errorMessage", "MLBポストシーズン情報の取得に失敗しました。");
        }
        return "mlb-postseason";
    }

    private void preparePostseasonNavigation(String from, String postseasonSeason, Model model) {
        // 非数値や整数の範囲外も通常画面へ戻れるよう、年度を文字列で受け取って検証します。
        Integer validSeason = null;
        try {
            if (postseasonSeason != null) {
                int year = Integer.parseInt(postseasonSeason);
                if (MlbPostseasonRules.supports(year)) {
                    validSeason = year;
                }
            }
        } catch (NumberFormatException e) {
            // 不正な年度は補完せず、ポストシーズンへの戻り先を無効にします。
            validSeason = null;
        }

        // 順位表など既存の遷移元を保持し、有効な年度だけを独立した属性として渡します。
        model.addAttribute("from", from);
        model.addAttribute("postseasonSeason", validSeason);
        model.addAttribute("postseasonReturn", "postseason".equals(from) && validSeason != null);
    }

    private void prepareTeamListNavigation(String from, String league, String division, Model model) {
        // チーム一覧経由の場合だけ検索条件を検証し、別の画面経路へ影響させずに保持します。
        if ("teams".equals(from)) {
            model.addAttribute("league", selectFilter(league, defaultTeamLeague, TEAM_LEAGUE_FILTERS, true));
            model.addAttribute("division", selectFilter(division, defaultTeamDivision, TEAM_DIVISION_FILTERS, false));
        } else {
            // チーム一覧以外の既存経路では絞り込み条件を持ち込みません。
            model.addAttribute("league", null);
            model.addAttribute("division", null);
        }
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    private String handleStandingsTypeMismatch(MethodArgumentTypeMismatchException exception, Model model) {
        // 順位表の年度以外の型変換エラーは再送出し、Spring MVCの既存のエラー処理に委ねます。
        if (!"season".equals(exception.getName())
                || !"standings".equals(exception.getParameter().getMethod().getName())) {
            throw exception;
        }

        // 数値に変換できない年度ではAPIを呼び出さず、再選択用のフォームとエラーを表示します。
        int currentYear = prepareStandingsModel(2025, model);
        model.addAttribute("errorMessage", "年度は2000年から" + currentYear + "年までの整数で指定してください。");
        return "mlb-standings";
    }

    private int prepareStandingsModel(int selectedSeason, Model model) {
        // 日本時間の現在年から2000年までの年度を、新しい順に生成して画面に渡します。
        int currentYear = LocalDate.now(ZoneId.of("Asia/Tokyo")).getYear();
        List<Integer> seasonOptions = IntStream.iterate(currentYear, year -> year >= 2000, year -> year - 1)
                .boxed().toList();
        model.addAttribute("season", selectedSeason);
        model.addAttribute("currentYear", currentYear);
        model.addAttribute("seasonOptions", seasonOptions);

        // 入力年度の範囲確認にも同じ現在年を使用できるように返します。
        return currentYear;
    }

}
