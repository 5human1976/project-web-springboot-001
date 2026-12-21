package uechi.comparisons.hitting;

import java.time.Year;
import java.time.ZoneId;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;
import uechi.assets.MlbAssetModelAssembler;
import uechi.rankings.hitting.MlbHittingRankingItem;
import uechi.rankings.hitting.MlbHittingSeasonData.GameType;

/**
 * 【ソースファイル名】
 * MlbHittingComparisonController.java
 *
 * 【概要】
 * 野手比較の選択条件を検証し、年度別の候補と比較結果を画面に渡します。
 *
 * 【作成日】2026-12-21
 * 【最終更新日】2026-12-22
 *
 * @author masa
 * @version 1.0
 */
@Controller
public class MlbHittingComparisonController {
    private static final Set<String> KEYS = Set.of("seasonA", "seasonB", "gameType", "playerA", "playerB");
    private final MlbHittingComparisonService service;
    private final MlbAssetModelAssembler assets;
    private final JsonMapper mapper;

    MlbHittingComparisonController(MlbHittingComparisonService service, MlbAssetModelAssembler assets, JsonMapper mapper) {
        // 比較処理と表示用データの変換に必要な機能を受け取ります。
        this.service = service;
        this.assets = assets;
        this.mapper = mapper;
    }

    /**
     * 選択中の年度の候補と、両対象が揃った場合の比較結果を表示します。
     * @param request 比較条件を含む要求
     * @param model 画面に渡す属性
     * @return 野手比較のテンプレート名
     * @throws ResponseStatusException 比較条件が不正な場合
     */
    @GetMapping(MlbHittingComparisonNavigation.URL)
    public String show(HttpServletRequest request, Model model) {
        // 未選択と不正値を区別し、通信前に全条件を検証します。
        int current = Year.now(ZoneId.of("Asia/Tokyo")).getValue();
        int a, b;
        long left, right;
        GameType type;
        try {
            request.getParameterMap().forEach((key, values) -> {
                if (!KEYS.contains(key) || values.length != 1) {
                    throw new IllegalArgumentException();
                }
            });
            a = year(request.getParameter("seasonA"), current);
            b = year(request.getParameter("seasonB"), current);
            left = player(request.getParameter("playerA"));
            right = player(request.getParameter("playerB"));
            type = GameType.valueOf(Objects.requireNonNullElse(request.getParameter("gameType"), "R"));
            if (left > 0 && left == right && a == b) {
                throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        model.addAttribute("mlbLogo", assets.mlbLogo());
        model.addAttribute("years", IntStream.iterate(current, y -> y >= 2000, y -> y - 1).boxed().toList());
        model.addAttribute("gameType", type.name());
        List<String> warnings = new ArrayList<>();
        List<MlbHittingRankingItem> first, second;
        if (left > 0 && right > 0) {
            // 比較時の候補も同じ世代から取得し、再通信を防止します。
            var result = service.compare(new MlbHittingComparisonCondition(a, b, type, left, right));
            first = result.candidatesA();
            second = result.candidatesB();
            warnings.addAll(result.warnings());
            model.addAttribute("rows", result.rows());
            model.addAttribute("sides", List.of(result.a(), result.b()));
            model.addAttribute("detailQuery", MlbHittingComparisonNavigation.detailQuery(result.condition()));
            model.addAttribute("chart", mapper.writeValueAsString(MlbHittingChartData.build(result)));
            model.addAttribute("metrics", MlbHittingComparisonMetric.values());
            model.addAttribute("radar", result.radarVisible());
        } else {
            // 年度選択中は個人履歴や規定判定を要求しません。
            var candidates = service.candidates(a, b, type);
            candidates.forEach((year, result) -> {
                if (result.data() == null) {
                    warnings.add(year + "年の候補を取得できませんでした。");
                } else if (result.data().items().isEmpty()) {
                    warnings.add(year + "年の候補はありません。");
                }
                if (result.notice() != null) {
                    warnings.add(year + "年 " + result.notice());
                }
            });
            first = candidates.get(a).data() == null ? List.of() : candidates.get(a).data().items();
            second = candidates.get(b).data() == null ? List.of() : candidates.get(b).data().items();
        }
        // 選択肢は年度ごとに作成し、同名選手にはIDを併記します。
        model.addAttribute("slots", List.of(slot("A", a, left, first), slot("B", b, right, second)));
        model.addAttribute("warnings", warnings);
        return "mlb-hitting-comparison";
    }

    private Map<String, Object> slot(String key, int year, long id, List<MlbHittingRankingItem> items) {
        // 表示名を整え、移籍年の所属をすべて表示します。
        Map<Long, String> options = new LinkedHashMap<>();
        for (var item : items) {
            String teams = item.teams().stream().map(t -> Objects.toString(t.abbreviation(), t.name()))
                    .collect(Collectors.joining("/"));
            options.put(item.playerId(), Objects.toString(item.fullName(), "")
                    + " " + Objects.toString(item.japaneseName(), "") + " · " + teams
                    + (item.age() == null ? "" : " · " + (year - item.age()) + "年生") + " #" + item.playerId());
        }
        return Map.of("key", key, "year", year, "id", id, "options", options);
    }

    private int year(String raw, int current) {
        // 日本時間の現在年度を初期値とします。
        if (raw == null) {
            return current;
        }
        if (!raw.matches("[0-9]{4}") || Integer.parseInt(raw) < 2000 || Integer.parseInt(raw) > current) {
            throw new IllegalArgumentException();
        }
        return Integer.parseInt(raw);
    }

    private long player(String raw) {
        // 空欄だけを未選択として扱います。
        if (raw == null || raw.isEmpty()) {
            return 0;
        }
        if (!raw.matches("[1-9][0-9]{0,18}")) {
            throw new IllegalArgumentException();
        }
        return Long.parseLong(raw);
    }
}
