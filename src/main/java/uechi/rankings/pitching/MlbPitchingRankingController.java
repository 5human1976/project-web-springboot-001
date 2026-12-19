package uechi.rankings.pitching;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.IntStream;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.servlet.view.RedirectView;

import uechi.assets.AssetReference;
import uechi.assets.MlbAssetModelAssembler;
import uechi.rankings.pitching.MlbPitchingRankingCache.Result;
import uechi.rankings.pitching.MlbPitchingSeasonData.Key;

/**
 * 【ソースファイル名】
 * MlbPitchingRankingController.java
 *
 * 【概要】
 * 年度別の投手成績を検索条件と指定指標で順位付けし、年度と試合区分を指定した手動更新を受け付けます。
 *
 * 【作成日】2026-12-19
 * 【最終更新日】2026-12-19
 *
 * @author masa
 * @version 1.0
 */
@Controller
public class MlbPitchingRankingController {
    private static final String URL = MlbPitchingSearchCondition.URL;
    private static final String VIEW = "mlb-pitching-rankings";
    private static final String TOKEN = "pitchingRefreshToken";
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("uuuu/MM/dd HH:mm:ss")
            .withZone(ZoneId.of("Asia/Tokyo"));
    private final MlbPitchingRankingService service;
    private final MlbPitchingRankingCache cache;
    private final MlbAssetModelAssembler assets;

    MlbPitchingRankingController(MlbPitchingRankingService service, MlbPitchingRankingCache cache,
            MlbAssetModelAssembler assets) {
        // 年度成績の取得と更新直後の参照に使う依存先を設定します。
        this.service = service;
        this.cache = cache;
        this.assets = assets;
    }

    /**
     * 絞り込み後の投手ランキングと取得状態を表示します。
     * @param request 検索要求
     * @param response 入力不正時の応答
     * @param model 画面属性
     * @return ランキングのテンプレート名
     */
    @GetMapping(URL)
    public String show(HttpServletRequest request, HttpServletResponse response, Model model) {
        // 入力エラーでも再選択できるように年度選択肢を準備します。
        int current = cache.currentYear();
        model.addAttribute("mlbLogo", assets.mlbLogo());
        model.addAttribute("years", IntStream.rangeClosed(2000, current).boxed().sorted(Comparator.reverseOrder()).toList());
        model.addAttribute("metrics", MlbPitchingMetric.values());
        model.addAttribute("positions", MlbPitchingSearchCondition.POSITIONS);
        MlbPitchingSearchCondition q;
        Result result;
        boolean refreshed;
        try {
            q = MlbPitchingSearchCondition.parse(request.getParameterMap(), current, false);
            refreshed = q.values().equals(model.getAttribute("updatedConditions"));
            result = load(q, false, refreshed);
        } catch (IllegalArgumentException ex) {
            response.setStatus(400);
            model.addAttribute("invalid", true);
            return VIEW;
        }
        // 更新直後はキャッシュ上の同じ取得結果に限り更新時の状態を引き継ぎます。
        String state = result.state().name();
        if (refreshed) {
            if (result.data() == null) {
                model.addAttribute("refreshNotice", "更新に失敗したか、更新結果が残っていません。再度お試しください。");
            } else if (result.data().fetchedAt().equals(model.getAttribute("updatedAt"))) {
                state = model.getAttribute("updatedState").toString();
            } else {
                model.addAttribute("refreshNotice", "別の要求で取得したデータを表示しています。");
            }
        }
        model.addAttribute("season", q.season());
        model.addAttribute("gameType", q.gameType().name());
        model.addAttribute("refreshToken", token(request.getSession()));
        model.addAttribute("state", state);
        model.addAttribute("params", q.values());
        model.addAttribute("selected", q.sort());
        model.addAttribute("ascending", q.ascending());
        model.addAttribute("size", q.size());
        model.addAttribute("mode", q.values().getOrDefault("qualification", "qualified"));
        if (result.data() == null) {
            return VIEW;
        }

        // 絞り込み前の選択肢を保持し、規定情報の障害と該当者ゼロを区別します。
        var data = result.data();
        model.addAttribute("fetchedAt", TIME.format(data.fetchedAt()));
        model.addAttribute("warnings", data.warnings());
        model.addAttribute("total", q.qualified() && result.qualifiedIds() != null
                ? result.qualifiedIds().size() : data.items().size());
        model.addAttribute("teams", data.teams().values().stream()
                .sorted(Comparator.comparing(MlbPitchingTeamMembership::name)).toList());
        Map<String, String> countries = new TreeMap<>();
        data.items().stream().map(p -> MlbPitchingSearchCondition.countryKey(p.country()))
                .filter(Objects::nonNull).distinct().forEach(k -> countries.put(k, MlbPitchingSearchCondition.countryLabel(k)));
        if (q.values().containsKey("country")) {
            countries.computeIfAbsent(q.values().get("country"), MlbPitchingSearchCondition::countryLabel);
        }
        model.addAttribute("countries", countries);
        if (q.qualified() && result.qualifiedIds() == null) {
            model.addAttribute("qualificationFailed", true);
            return VIEW;
        }
        var resultPage = MlbPitchingRankingResult.build(data, q, result.qualifiedIds());
        model.addAttribute("result", resultPage);
        model.addAttribute("rows", resultPage.rows());
        model.addAttribute("params", q.parameters(resultPage.page()));
        addLinks(model, q, resultPage);
        return VIEW;
    }

    private Result load(MlbPitchingSearchCondition q, boolean manual, boolean refreshed) {
        // 年度別の球団マスターが既にあれば更新や規定投球回取得の前に検証します。
        var key = new Key(q.season(), q.gameType());
        if (refreshed) {
            return cache.peek(key);
        }
        if (q.teamId() != null) {
            q.validateTeams(cache.peek(key).data());
        }
        var result = service.load(q.season(), q.gameType(), manual, q.qualified());
        q.validateTeams(result.data());
        return result;
    }

    private void addLinks(Model model, MlbPitchingSearchCondition q, MlbPitchingRankingResult result) {
        // 表示対象ページだけで参照を共有し、旧名称の球団にはロゴを要求しません。
        Map<Long, AssetReference> logos = new LinkedHashMap<>();
        Map<Long, String> details = new LinkedHashMap<>();
        String query = MlbPitchingRankingNavigation.detailQuery(q, result.page());
        for (var row : result.rows()) {
            var player = row.player();
            details.put(player.playerId(), "/mlb/player/" + player.playerId() + "?" + query);
            for (var club : player.teams()) {
                if (club.logoAllowed() && !logos.containsKey(club.teamId())) {
                    logos.put(club.teamId(), assets.teamLogo(club.teamId()));
                }
            }
        }
        model.addAttribute("teamLogos", logos);
        model.addAttribute("playerDetails", details);

        // 並べ替えでは先頭へ戻し、ページ移動では他の検索条件を維持します。
        Map<String, String> sorts = new LinkedHashMap<>();
        for (var metric : MlbPitchingMetric.values()) {
            sorts.put(metric.key, q.sortUrl(metric));
        }
        Map<Integer, String> pages = new LinkedHashMap<>();
        for (int page = 1; page <= result.pages(); page++) {
            pages.put(page, MlbPitchingSearchCondition.url(q.parameters(page)));
        }
        model.addAttribute("sorts", sorts);
        model.addAttribute("pages", pages);
    }

    private String token(HttpSession session) {
        // 同一セッションの複数タブでも更新トークンを共有します。
        synchronized (session) {
            if (!(session.getAttribute(TOKEN) instanceof String)) {
                session.setAttribute(TOKEN, UUID.randomUUID().toString());
            }
            return (String) session.getAttribute(TOKEN);
        }
    }

    private boolean valid(HttpServletRequest request) {
        // URLへのトークン混入と別サイトからの送信を拒否します。
        String origin = request.getHeader("Origin");
        String url = request.getRequestURL().toString();
        String type = request.getContentType();
        var session = request.getSession(false);
        String[] supplied = request.getParameterValues("refreshToken");
        return type != null && type.split(";", 2)[0].trim().equalsIgnoreCase("application/x-www-form-urlencoded")
                && request.getQueryString() == null && !"cross-site".equals(request.getHeader("Sec-Fetch-Site"))
                && (origin == null || java.util.Collections.list(request.getHeaders("Origin")).size() == 1
                        && origin.equalsIgnoreCase(url.substring(0, url.length() - request.getRequestURI().length())))
                && session != null && session.getAttribute(TOKEN) instanceof String expected
                && supplied != null && supplied.length == 1
                && MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), supplied[0].getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 表示中の年度・試合区分を更新し、検索条件と補正後のページを復元します。
     * @param request 更新要求
     * @param response 拒否時の応答
     * @param flash 更新後の通知
     * @return 303の遷移先。不正な要求の場合はnull
     */
    @PostMapping(URL + "/refresh")
    public RedirectView refresh(HttpServletRequest request, HttpServletResponse response, RedirectAttributes flash) {
        // 更新元と年度・区分を検証してから対象キーだけを更新します。
        if (!valid(request)) {
            response.setStatus(403);
            return null;
        }
        MlbPitchingSearchCondition q;
        Result result;
        try {
            q = MlbPitchingSearchCondition.parse(request.getParameterMap(), cache.currentYear(), true);
            result = load(q, true, false);
        } catch (IllegalArgumentException ex) {
            response.setStatus(400);
            return null;
        }
        // 更新で人数が減った場合は、補正済みのページへリダイレクトします。
        var params = q.values();
        if (result.data() != null && (!q.qualified() || result.qualifiedIds() != null)) {
            var page = MlbPitchingRankingResult.build(result.data(), q, result.qualifiedIds());
            params = q.parameters(page.page());
        }
        flash.addFlashAttribute("updatedConditions", params);
        flash.addFlashAttribute("updatedState", result.state().name());
        if (result.data() != null) {
            flash.addFlashAttribute("updatedAt", result.data().fetchedAt());
        }
        flash.addFlashAttribute("refreshNotice", switch (result.state()) {
            case FRESH -> q.qualified() && result.qualifiedIds() == null ? "規定投球回情報の更新に失敗しました。" : "データを更新しました。";
            case PARTIAL -> result.notice() == null ? "一部のデータを更新しました。" : "更新に失敗しました。";
            default -> "更新に失敗しました。";
        });

        // WARのコンテキストパスを含む同じ年度・区分へ303で戻します。
        var view = new RedirectView(MlbPitchingSearchCondition.url(params), true);
        view.setExposeModelAttributes(false);
        view.setStatusCode(HttpStatus.SEE_OTHER);
        return view;
    }
}
