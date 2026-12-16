package uechi.players;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Year;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.ui.ModelMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.view.RedirectView;

import uechi.assets.AssetReference;
import uechi.assets.MlbAssetModelAssembler;
import uechi.players.MlbPlayerListCache.LoadResult;
import uechi.players.MlbPlayerListCache.State;

/**
 * 【ソースファイル名】
 * MlbPlayerListController.java
 *
 * 【概要】
 * 年度別の選手一覧を表示し、同一セッションからの手動更新と更新後の再表示を制御します。
 *
 * 【作成日】2026-12-16
 * 【最終更新日】2026-12-16
 *
 * @author masa
 * @version 1.0
 */
@Controller
public class MlbPlayerListController {
    private static final ZoneId JST = ZoneId.of("Asia/Tokyo");
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss").withZone(JST);
    private static final String TOKEN = MlbPlayerListController.class.getName() + ".token";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Set<String> SAFE_WARNINGS = Set.of(
            "日本語名の取得に失敗しました。", "不足プロフィールの取得に失敗しました。",
            "所属・登録履歴の取得に失敗しました。", "現行球団名の取得に失敗しました。",
            "年度別ロスターの取得に失敗しました。", "球団別の出場実績を照合できない選手がいます。",
            "所属球団の一部を確認できません。", "通信制限または取得期限により一部の情報を取得できません。",
            "同時取得の上限に達しました。");

    private final MlbPlayerListService service;
    private final MlbPlayerListCache cache;
    private final MlbAssetModelAssembler assets;

    public MlbPlayerListController(MlbPlayerListService service, MlbPlayerListCache cache,
            MlbAssetModelAssembler assets) {
        // 一覧の取得、更新後の参照、共通ヘッダー画像の解決を各担当クラスに委譲します。
        this.service = service;
        this.cache = cache;
        this.assets = assets;
    }

    /**
     * 年度別の出場選手と取得状態を表示します。
     *
     * @param request 年度指定とセッションを含む要求
     * @param response 不正入力時の応答
     * @param model 一覧表示用の属性
     * @return 選手一覧テンプレート名
     */
    @GetMapping("/mlb/players")
    public String players(HttpServletRequest request, HttpServletResponse response, Model model) {
        // 未指定時に限り日本時間の現在年を選択し、不正な年度では取得処理を行いません。
        int current = Year.now(JST).getValue();
        model.addAllAttributes(form(current));
        response.setHeader("Cache-Control", "no-store");
        MlbPlayerSearchCondition q;
        LoadResult result;
        boolean redirected;
        try {
            q = MlbPlayerSearchCondition.parse(request.getParameterMap(), current, false);
            redirected = Integer.valueOf(q.season()).equals(model.getAttribute("updatedSeason"))
                    && (model.getAttribute("updatedConditions") == null || q.values().equals(model.getAttribute("updatedConditions")));
            if (redirected) {
                // 更新後は追放済みの場合も再取得を行わず、保持中のデータだけを照合します。
                result = cache.peek(q.season());
                MlbPlayerListService.validateTeam(q, result.data());
            } else {
                result = q.teamId() == null ? service.getSeason(q.season()) : service.forTeam(q, false);
            }
        } catch (IllegalArgumentException ex) {
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            model.addAttribute("errorMessage", inputError(current));
            return "mlb-players";
        }

        // 取得不能の場合も入力条件を保持し、同じ条件で更新できるようにします。
        model.addAttribute("season", q.season());
        model.addAttribute("refreshToken", token(request.getSession()));
        model.addAttribute("params", q.values());
        model.addAttribute("sort", q.sort());
        model.addAttribute("direction", q.descending() ? "desc" : "asc");
        model.addAttribute("size", q.size());
        model.addAttribute("filtered", q.values().keySet().stream()
                .anyMatch(k -> !Set.of("season", "sort", "direction", "size", "page", "positionMode").contains(k)));
        State state = result.state();
        model.addAttribute("state", state.name());
        model.addAttribute("warnings", result.warnings().stream().filter(SAFE_WARNINGS::contains).toList());
        if (redirected) {
            model.addAttribute("refreshNotice", refreshNotice(model, result));
        }

        // 取得不能と出場者0人を区別し、部分データや旧データの取得時刻も日本時間で表示します。
        var data = result.data();
        model.addAttribute("fetchedAt", data == null || data.fetchedAt() == null ? "-" : TIMESTAMP.format(data.fetchedAt()));
        if (data != null && state != State.UNAVAILABLE) {
            model.addAttribute("total", data.players().size());
            var resultPage = MlbPlayerListResult.search(data, q);
            model.addAttribute("result", resultPage);
            var params = q.at(resultPage.page());
            model.addAttribute("params", params);
            String query = MlbPlayerListNavigation.detailQuery(params);
            model.addAttribute("rows", resultPage.players().stream()
                    .map(p -> new Row(p, country(p.birthCountry(), data.options().countries()),
                            "/mlb/player/" + p.playerId() + "?" + query)).toList());
            model.addAttribute("teamLogos", teamLogos(resultPage));
            addLinks(model, q, resultPage);
            addOptions(model, data.options());
        }
        return "mlb-players";
    }

    private void addLinks(Model model, MlbPlayerSearchCondition q, MlbPlayerListResult page) {
        // 表示中のページと前後のページ、先頭と末尾に移動できるURLを作成します。
        var pages = new LinkedHashMap<Integer, String>();
        for (int n = 1; n <= page.pages(); n++) {
            if (n == 1 || n == page.pages() || Math.abs(page.page() - n) <= 2) {
                pages.put(n, MlbPlayerSearchCondition.url(q.at(n)));
            }
        }
        model.addAttribute("pages", pages);
        var sorts = new LinkedHashMap<String, String>();
        MlbPlayerSearchCondition.SORTS.forEach(key -> sorts.put(key, q.sortUrl(key)));
        model.addAttribute("sorts", sorts);
    }

    private void addOptions(Model model, MlbPlayerSeasonData.Options options) {
        // 検索結果が0人でも、年度全体の選択肢を維持します。
        var teams = new LinkedHashMap<String, String>();
        options.teams().stream().sorted(Comparator.comparing(MlbPlayerSeasonData.TeamOption::name,
                Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER)))
                .forEach(t -> teams.put(Long.toString(t.id()), t.name() == null ? Long.toString(t.id()) : t.name()));
        var countries = new LinkedHashMap<String, String>();
        options.countries().forEach((key, label) -> countries.put(MlbPlayerListResult.countryKey(key), label));
        model.addAttribute("teams", teams);
        model.addAttribute("countries", countries);
    }

    private Map<Long, AssetReference> teamLogos(MlbPlayerListResult page) {
        // 年度別の名称照合を通過した表示対象だけを、球団ごとに一度参照します。
        var logos = new LinkedHashMap<Long, AssetReference>();
        for (var player : page.players()) {
            for (var club : player.memberships()) {
                if (club.logoEligible()) {
                    logos.computeIfAbsent(club.teamId(), assets::teamLogo);
                }
            }
        }
        return logos;
    }

    /** 選手情報、出身国の表示名、一覧の確定条件を含む選手詳細URLを保持します。 */
    public record Row(MlbPlayerListItem player, String country, String detailUrl) {}

    private String country(String raw, Map<String, String> labels) {
        // 年度データ作成時と同じ正規化キーで日本語表示名を参照します。
        return raw == null ? "-" : labels.getOrDefault(MlbPlayerListService.canonicalCountry(raw), raw);
    }

    private String refreshNotice(Model model, LoadResult result) {
        // 更新から再表示までに他の年度の取得で追放された場合も再送信を誘発しないようにします。
        State updated = (State) model.getAttribute("updatedState");
        if (Boolean.TRUE.equals(model.getAttribute("refreshLimited"))) {
            return "同時取得の上限に達したため、更新できませんでした。";
        }
        if (result.state() == State.UNAVAILABLE && updated != State.UNAVAILABLE) {
            return "更新結果がキャッシュにありません。年度を選んで再表示してください。";
        }
        if (result.data() != null && !java.util.Objects.equals(result.data().fetchedAt(), model.getAttribute("updatedAt"))) {
            return "別の要求で取得された最新のデータを表示しています。";
        }
        return switch (updated) {
            case FRESH -> "選手情報を更新しました。";
            case PARTIAL -> "取得できた情報のみ更新しました。";
            case STALE, UNAVAILABLE -> "選手情報を更新できませんでした。";
        };
    }

    private ModelMap form(int current) {
        // 不正な年度の送信後も共通ヘッダーと年度選択を表示します。
        return new ModelMap("mlbLogo", assets.mlbLogo()).addAttribute("seasonOptions",
                IntStream.iterate(current, n -> n >= 2000, n -> n - 1).boxed().toList())
                .addAttribute("params", Map.of()).addAttribute("teams", Map.of()).addAttribute("countries", Map.of())
                .addAttribute("sides", Map.of("R", "右", "L", "左", "S", "両"))
                .addAttribute("positions", MlbPlayerSearchCondition.POSITIONS)
                .addAttribute("sort", "name").addAttribute("direction", "asc").addAttribute("size", 50)
                .addAttribute("sortKeys", MlbPlayerSearchCondition.SORTS)
                .addAttribute("sortLabels", List.of("選手名", "所属球団", "背番号", "主ポジション", "実出場",
                        "年齢（歳）", "打席", "投球", "身長（cm）", "体重（kg）", "出身国", "選手ID"));
    }

    private String inputError(int current) {
        // 不正な入力値を応答に含めず、有効な年度の範囲を案内します。
        return "検索条件が不正です。数値の範囲や球団・リーグ・地区の組み合わせを確認してください。年度は2000年から" + current + "年までの整数で指定してください。";
    }

    private String token(HttpSession session) {
        // 複数タブでも同じセッションのフォームを使えるように乱数を一度だけ生成します。
        synchronized (session) {
            if (session.getAttribute(TOKEN) instanceof String existing) {
                return existing;
            }
            byte[] bytes = new byte[32];
            RANDOM.nextBytes(bytes);
            String value = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
            session.setAttribute(TOKEN, value);
            return value;
        }
    }

    private boolean validForm(HttpServletRequest request) {
        // URLに含まれるトークンや別サイトからの送信は受け付けません。
        String origin = request.getHeader("Origin");
        String url = request.getRequestURL().toString();
        String expectedOrigin = url.substring(0, url.length() - request.getRequestURI().length());
        String type = request.getContentType();
        if (type == null || !"application/x-www-form-urlencoded".equalsIgnoreCase(type.split(";", 2)[0].trim())
                || request.getQueryString() != null || "cross-site".equals(request.getHeader("Sec-Fetch-Site"))
                || (origin != null && !origin.equalsIgnoreCase(expectedOrigin))) {
            return false;
        }

        // 未発行・重複送信パラメータ・他セッションの値を拒否します。
        HttpSession session = request.getSession(false);
        String[] supplied = request.getParameterValues("refreshToken");
        return session != null && session.getAttribute(TOKEN) instanceof String expected
                && supplied != null && supplied.length == 1
                && MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), supplied[0].getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 選択年度の手動更新結果を次の一覧要求に引き継ぎます。
     *
     * @param request 更新フォームの送信内容
     * @param response 検証失敗時の応答
     * @param redirect 一度だけ引き継ぐ更新結果
     * @return 一覧への303リダイレクトまたは入力エラー画面。送信元やトークンが不正な場合は403を設定してnull
     */
    @PostMapping("/mlb/players/refresh")
    public ModelAndView refresh(HttpServletRequest request, HttpServletResponse response, RedirectAttributes redirect) {
        // 検証に失敗した場合は外部通信を開始せずに応答します。
        if (!validForm(request)) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            return null;
        }
        int current = Year.now(JST).getValue();
        MlbPlayerSearchCondition q;
        LoadResult result;
        try {
            q = MlbPlayerSearchCondition.parse(request.getParameterMap(), current, true);
            result = q.teamId() == null ? service.refresh(q.season()) : service.forTeam(q, true);
        } catch (IllegalArgumentException ex) {
            return new ModelAndView("mlb-players", form(current).addAttribute("errorMessage", inputError(current)),
                    HttpStatus.BAD_REQUEST);
        }

        // 更新用トークンを除いた確定条件に限り、固定の一覧URLへ引き継ぎます。
        redirect.addFlashAttribute("updatedSeason", q.season());
        redirect.addFlashAttribute("updatedConditions", q.values());
        redirect.addFlashAttribute("updatedState", result.state());
        redirect.addFlashAttribute("refreshLimited", result.warnings().contains("同時取得の上限に達しました。"));
        if (result.data() != null) {
            redirect.addFlashAttribute("updatedAt", result.data().fetchedAt());
        }
        RedirectView view = new RedirectView(MlbPlayerSearchCondition.url(q.values()), true);
        view.setExposeModelAttributes(false);
        view.setStatusCode(HttpStatus.SEE_OTHER);
        return new ModelAndView(view);
    }
}
