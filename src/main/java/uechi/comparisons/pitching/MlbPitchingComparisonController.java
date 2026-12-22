package uechi.comparisons.pitching;

import java.math.RoundingMode;
import java.time.Year;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;
import uechi.assets.AssetReference;
import uechi.assets.MlbAssetModelAssembler;
import uechi.comparisons.pitching.MlbPitchingComparisonResult.*;
import uechi.comparisons.pitching.MlbPitchingRadarService.*;
import uechi.rankings.pitching.*;
import uechi.rankings.pitching.MlbPitchingRankingCache.Result;
import uechi.rankings.pitching.MlbPitchingSeasonData.GameType;

/**
 * 【ソースファイル名】
 * MlbPitchingComparisonController.java
 *
 * 【概要】
 * 投手比較の入力を検証し、取得状況、評価明細とグラフを画面に渡します。
 *
 * 【作成日】2026-12-22
 * 【最終更新日】2026-12-23
 *
 * @author masa
 * @version 1.0
 */
@Controller
public class MlbPitchingComparisonController {
    private static final ZoneId JST = ZoneId.of("Asia/Tokyo");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("uuuu/MM/dd HH:mm 'JST'").withZone(JST);
    private final MlbPitchingComparisonService service;
    private final MlbAssetModelAssembler assets;
    private final JsonMapper mapper;

    MlbPitchingComparisonController(MlbPitchingComparisonService service, MlbAssetModelAssembler assets,
            JsonMapper mapper) {
        // 比較処理と既存のロゴ・JSON基盤を注入します。
        this.service = service;
        this.assets = assets;
        this.mapper = mapper;
    }

    /**
     * 投手の年度別候補と、選択が揃った場合の比較結果を表示します。
     * @param request 比較条件を含む要求
     * @param model 比較画面の表示情報
     * @return 投手比較テンプレート名
     * @throws ResponseStatusException 入力が不正な場合
     */
    @GetMapping(MlbPitchingComparisonNavigation.URL)
    public String show(HttpServletRequest request, Model model) {
        // 不正な指定を年度取得より先に拒否します。
        int current = Year.now(JST).getValue();
        MlbPitchingComparisonCondition.Selection selection;
        try {
            selection = MlbPitchingComparisonCondition.parse(request.getParameterMap(), current);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        model.addAttribute("years", IntStream.iterate(current, y -> y >= 2000, y -> y - 1).boxed().toList());
        model.addAttribute("mlbLogo", assets.mlbLogo());
        model.addAttribute("gameType", selection.gameType().name());

        // 候補更新と比較を分け、同一要求で年度を再取得しないようにします。
        var condition = selection.selected();
        if (condition == null) {
            var candidates = service.candidates(selection.seasonA(), selection.seasonB(), selection.gameType());
            model.addAttribute("slots", List.of(
                    candidate("A", selection.seasonA(), selection.playerA(), candidates.get(selection.seasonA())),
                    candidate("B", selection.seasonB(), selection.playerB(), candidates.get(selection.seasonB()))));
        } else {
            var result = service.compare(condition);
            var a = result.a();
            var b = result.b();
            model.addAttribute("slots", List.of(slot("A", a.season(), a.playerId(), a.candidates(), a.quality()),
                    slot("B", b.season(), b.playerId(), b.candidates(), b.quality())));
            if (a.item() != null || b.item() != null) {
                comparison(model, result);
            }
        }
        return "mlb-pitching-comparison";
    }

    record Slot(String key, int year, Long id, Map<Long, String> options, String status, String message) {}

    private Slot candidate(String key, int year, Long id, Result result) {
        // 取得失敗時にも年度と取得状態を維持します。
        return slot(key, year, id, result.data() == null ? List.of() : result.data().items(), Quality.annual(result));
    }

    private Slot slot(String key, int year, Long id, List<MlbPitchingRankingItem> items, Quality quality) {
        // 同名投手を生年・所属・IDで識別できるようにします。
        Map<Long, String> options = new LinkedHashMap<>();
        for (var item : items) {
            String teams = item.teams().stream().map(t -> Objects.toString(t.abbreviation(), t.name()))
                    .collect(Collectors.joining("/"));
            options.put(item.playerId(), (Objects.toString(item.fullName(), "") + " "
                    + Objects.toString(item.japaneseName(), "")).strip()
                    + (teams.isEmpty() ? "" : " · " + teams)
                    + (item.age() == null ? "" : " · " + (year - item.age()) + "年生") + " #" + item.playerId());
        }
        // 集団の完全性を確認できない場合は選手の不在と断定しないようにします。
        String message = null;
        if (quality.coverage() == Coverage.EMPTY) {
            message = "この年度・区分の投手成績はありません。";
        } else if (quality.coverage() == Coverage.UNKNOWN || quality.coverage() == Coverage.INCOMPLETE) {
            message = options.isEmpty() ? "投手候補を取得できませんでした。" : "投手候補の完全性を確認できません。";
        } else if (id != null && !options.containsKey(id)) {
            message = "指定された投手はこの年度・区分の候補にいません。選び直してください。";
        }
        return new Slot(key, year, id, options, status(quality), message);
    }

    private void comparison(Model model, MlbPitchingComparisonResult result) {
        // 取得した表示対象だけからロゴを解決し、旧名称の所属には適用しません。
        Map<Long, AssetReference> logos = new HashMap<>();
        var sides = List.of(result.a(), result.b());
        for (var side : sides) {
            if (side.item() != null) {
                side.item().teams().stream().filter(MlbPitchingTeamMembership::logoAllowed)
                        .forEach(t -> logos.computeIfAbsent(t.teamId(), assets::teamLogo));
            }
        }
        var charts = result.charts();
        model.addAttribute("logos", logos);
        model.addAttribute("sides", sides);
        model.addAttribute("cards", sides.stream().map(s -> card(s, result.condition().gameType())).toList());
        model.addAttribute("rows", result.rows());
        // 基本情報の3指標は、詳細表と同じ年度合算行を表示します。
        model.addAttribute("highlights", List.of(MlbPitchingMetric.ERA, MlbPitchingMetric.IP, MlbPitchingMetric.K)
                .stream().map(metric -> result.rows().get(metric.ordinal())).toList());
        model.addAttribute("descriptions", MlbPitchingMetric.values());
        model.addAttribute("swapped", result.condition().swapped());
        model.addAttribute("detailQuery", MlbPitchingComparisonNavigation.playerQuery(result.condition()));
        model.addAttribute("radarVisible", !charts.radar().isEmpty());
        model.addAttribute("lines", charts.lines().stream().map(l -> l.name() + " · " + status(l.quality())
                + (l.quality().coverage() == Coverage.EMPTY ? "（履歴なし）" : "")).toList());
        model.addAttribute("bars", charts.bars());
        Map<String, String> metrics = new LinkedHashMap<>();
        for (var metric : MlbPitchingComparisonMetric.values()) {
            String description = metric.base == null ? "9回当たり被本塁打" : metric.base.description;
            metrics.put(metric.name(), metric.label + " · " + description);
        }
        model.addAttribute("metrics", metrics);
        model.addAttribute("warnings", result.notices().stream().map(n -> n.scope() + "　" + n.message()).distinct().toList());

        // JSONを実行コードに埋め込まず、エスケープ対象の属性値として渡します。
        try {
            model.addAttribute("chart", mapper.writeValueAsString(charts));
        } catch (JacksonException ex) {
            model.addAttribute("chart", "");
        }
    }

    record Card(String role, String minimum, String hands, String status, List<String> reasons, List<Detail> details) {}
    record Detail(String label, String actual, String score, String population, String note) {}

    private Card card(Side side, GameType type) {
        // 評価不能を含む全軸をHTMLでも確認できるようにします。
        var item = side.item();
        var reasons = new ArrayList<String>();
        var flags = side.evaluation().pitcherReasons();
        if (flags.contains(Reason.BELOW_MIN)) {
            reasons.add("最低投球回未到達のため参考評価");
        }
        if (flags.contains(Reason.OUT_UNKNOWN)) {
            reasons.add("投球回不明のため算出可能なK/BBのみ参考評価");
        }
        var min = side.role().minimumOuts(side.season(), type);
        String hands = item == null ? "" : hand(item.throwSide()) + "投・" + hand(item.batSide()) + "打";
        var details = side.evaluation().axes().stream().map(axis -> {
            String note = switch (axis.block()) {
                case UNKNOWN_ROLE -> "役割判定不能";
                case UNVERIFIED -> "集団未確認・評価保留";
                case TOO_FEW -> "評価人数不足";
                case NO_VALUE -> "未算出";
                case NONE -> axis.axisReasons().contains(Reason.SMALL_POOL) ? "参考（少人数）"
                        : flags.isEmpty() ? "" : "参考";
            };
            return new Detail(axis.metric().name().replace('_', '/'),
                    item == null ? "-" : axis.metric().actual(item.stats()),
                    axis.score() == null ? "-" : axis.score().setScale(1, RoundingMode.HALF_UP).toPlainString(),
                    axis.population() < 0 ? "-" : axis.population() + "人", note);
        }).toList();
        return new Card(side.role().label, min.isPresent() ? "最低 " + min.getAsInt() / 3 + "回" : "",
                hands, status(side.quality()), reasons, details);
    }

    private String hand(String code) {
        // APIの左右区分を日本語に変換します。
        return switch (Objects.toString(code, "")) {
            case "R" -> "右";
            case "L" -> "左";
            case "S" -> "両";
            default -> "-";
        };
    }

    private String status(Quality quality) {
        // 取得品質の警告は統計上の参考評価と分離します。
        String state = switch (quality.state()) {
            case FRESH -> "取得済み";
            case PARTIAL -> "一部取得";
            case STALE -> "旧データ";
            case UNAVAILABLE -> "取得失敗";
        };
        var reasons = quality.reasons();
        if (reasons.contains(DataReason.STATS_PARTIAL)) state += "・成績に不足または未確認項目あり";
        if (reasons.contains(DataReason.PROFILE)) state += "・プロフィール補完不足";
        if (reasons.contains(DataReason.MEMBERSHIP)) state += "・所属情報不足";
        if (reasons.contains(DataReason.RECOVERED_IP)) state += "・投球回補完あり";
        if (reasons.contains(DataReason.HISTORY_GAP)) state += "・年度履歴に不足あり";
        if (reasons.contains(DataReason.OLD_CACHE)) state += "・以前の取得値を使用";
        if (reasons.contains(DataReason.UPDATE_FAILED)) state += "・更新失敗";
        return state + (quality.fetchedAt() == null ? "" : "　" + TIME.format(quality.fetchedAt()));
    }
}
