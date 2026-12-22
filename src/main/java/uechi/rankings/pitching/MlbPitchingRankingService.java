package uechi.rankings.pitching;

import static uechi.MlbJsonUtils.getBattingStat;
import static uechi.rankings.pitching.MlbPitchingRankingApiService.MEMBERSHIP_BATCH;
import static uechi.rankings.pitching.MlbPitchingRankingApiService.id;
import static uechi.rankings.pitching.MlbPitchingRankingApiService.require;

import java.text.Normalizer;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;

import tools.jackson.databind.JsonNode;
import uechi.MlbJsonUtils;
import uechi.rankings.pitching.MlbPitchingRankingApiService.Deadline;
import uechi.rankings.pitching.MlbPitchingRankingCache.Result;
import uechi.rankings.pitching.MlbPitchingSeasonData.FetchIssue;
import uechi.rankings.pitching.MlbPitchingSeasonData.GameType;
import uechi.rankings.pitching.MlbPitchingSeasonData.Key;

/**
 * 【ソースファイル名】
 * MlbPitchingRankingService.java
 *
 * 【概要】
 * 年度・試合区分ごとの投手成績に所属と選手情報を補完し、必要時だけ規定投球回対象者を照合します。
 *
 * 【作成日】2026-12-18
 * 【最終更新日】2026-12-22
 *
 * @author masa
 * @version 1.0
 */
@Service
public class MlbPitchingRankingService {
    private static final Pattern JAPANESE = Pattern.compile("[\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}]");
    private final MlbPitchingRankingApiService api;
    private final MlbPitchingRankingCache cache;

    MlbPitchingRankingService(MlbPitchingRankingApiService api, MlbPitchingRankingCache cache) {
        // 通信とキャッシュの管理をそれぞれの担当に委譲します。
        this.api = api;
        this.cache = cache;
    }

    /**
     * 指定区分の年度合算成績を取得し、要求時だけ同世代の規定投球回判定を付けます。
     * @param season 対象年度
     * @param type レギュラーまたはポストシーズン
     * @param manual 手動更新ならtrue
     * @param qualified 規定投球回の対象者を照合するならtrue
     * @return 取得状態、成績、規定対象者（未判定ならnull）
     * @throws IllegalArgumentException 年度または区分が対象外の場合
     */
    public Result load(int season, GameType type, boolean manual, boolean qualified) {
        // 規定判定までを一つの取得予算で管理します。
        return load(season, type, manual, qualified, Deadline.after(Duration.ofSeconds(120)));
    }

    /**
     * 比較全体の期限を引き継ぎ、規定投球回照合を伴わない年度成績を取得します。
     * @param season 対象年度
     * @param type 試合区分
     * @param endNanos System.nanoTime基準の終了時刻
     * @return 取得状態と年度合算成績
     * @throws IllegalStateException 期限超過または中断の場合
     * @throws IllegalArgumentException 年度または区分が対象外の場合
     */
    public Result loadForComparison(int season, GameType type, long endNanos) {
        // 年度ごとに取得時間が延長されないようにします。
        return load(season, type, false, false, new Deadline(endNanos));
    }

    private Result load(int season, GameType type, boolean manual, boolean qualified, Deadline deadline) {
        // 入力と残り時間を確認してから既存キャッシュに接続します。
        deadline.remaining();
        Key key = new Key(season, type);
        if (season > cache.currentYear()) {
            throw new IllegalArgumentException("未来の年度は指定できません。");
        }
        Result base = cache.get(key, manual, deadline, () -> loadSeason(key, deadline));
        // 世代交代で未判定になった場合だけ、新しい世代で一度再評価します。
        for (int attempt = 0; qualified && attempt < 2; attempt++) {
            if (base.data() == null || base.qualifiedIds() != null || base.notice() != null) {
                break;
            }
            var snapshot = base.data();
            Result checked = cache.qualified(snapshot, deadline, () -> loadQualified(snapshot, deadline));
            if (checked.data() != null || attempt == 1 || deadline.end() - System.nanoTime() <= 0) {
                return checked;
            }
            base = cache.peek(key);
        }
        return base;
    }

    private Set<Long> loadQualified(MlbPitchingSeasonData base, Deadline deadline) {
        // 規定対象者の増減や成績の更新を検出し、違う時点の判定が混ざるのを防止します。
        var rows = api.stats(base.key(), true, deadline);
        int matched = 0;
        for (var item : base.items()) {
            deadline.remaining();
            var row = rows.get(item.playerId());
            if (row != null) {
                require(item.stats().sameValues(MlbPitchingStats.parse(row.path("stat"))));
                matched++;
            }
        }
        require(matched == rows.size());
        return Set.copyOf(rows.keySet());
    }

    private MlbPitchingSeasonData loadSeason(Key key, Deadline deadline) {
        // 出場者の母集団は対象区分のAllだけから構成します。
        int year = key.season();
        int current = cache.currentYear();
        var master = api.teams(year, deadline);
        var rows = api.stats(key, false, deadline);
        Set<String> warnings = new LinkedHashSet<>();
        var issues = java.util.EnumSet.noneOf(FetchIssue.class);
        var transfers = rows.entrySet().stream()
                .filter(e -> e.getValue().path("numTeams").asInt(0) > 1)
                .map(Map.Entry::getKey).toList();
        Map<Long, List<Long>> details = new HashMap<>();
        for (int i = 0; i < transfers.size(); i += MEMBERSHIP_BATCH) {
            // 球団別の成績は合算せず、出場した球団のIDだけを採用します。
            var batch = transfers.subList(i, Math.min(i + MEMBERSHIP_BATCH, transfers.size()));
            details.putAll(optional(warnings, issues, FetchIssue.MEMBERSHIP, "移籍情報", deadline,
                    () -> api.memberships(key, batch, deadline)));
        }
        var names = rows.isEmpty() ? Map.<Long, JsonNode>of()
                : optional(warnings, issues, FetchIssue.PROFILE, "日本語名", deadline, () -> api.names(year, deadline));
        var reference = year == current ? master
                : optional(warnings, issues, FetchIssue.MEMBERSHIP, "現行球団名", deadline, () -> api.teams(current, deadline));
        var teams = teams(master, reference, warnings, issues);
        List<MlbPitchingRankingItem> items = new ArrayList<>();
        for (var entry : rows.entrySet()) {
            // アウト数ゼロの投手や野手登板も含め、プロフィール不足で年度合算行が消えないようにします。
            deadline.remaining();
            long playerId = entry.getKey();
            var row = entry.getValue();
            var player = row.path("player");
            Integer count = getBattingStat(row, "numTeams");
            Long team = id(row.path("team"));
            var ids = new LinkedHashSet<>(details.getOrDefault(playerId, List.of()));
            if (team != null) {
                ids.add(team);
            }
            var clubs = ids.stream().map(teams::get).filter(Objects::nonNull).toList();
            boolean complete = count != null && count > 0 && clubs.size() == count;
            if (!complete) {
                issues.add(FetchIssue.MEMBERSHIP);
                warnings.add("所属球団をすべて確認できない選手がいます。");
            }
            String name = text(player, "fullName");
            String country = text(player, "birthCountry");
            String position = text(player.path("primaryPosition"), "abbreviation");
            String side = text(player.path("batSide"), "code");
            String throwSide = text(player.path("pitchHand"), "code");
            Integer age = MlbJsonUtils.calculateAge(text(player, "birthDate"), LocalDate.of(year, 12, 31));
            if (name == null || country == null || position == null || side == null
                    || throwSide == null || age == null) {
                issues.add(FetchIssue.PROFILE);
                warnings.add("一部のプロフィールが不明です。");
            }
            var stats = MlbPitchingStats.parse(row.path("stat"));
            // 補完と矛盾を区別し、投球回に依存しない成績の閲覧を維持します。
            switch (stats.inningsStatus()) {
                case CONFLICT -> warnings.add("投球回とアウト数が一致しないため、一部の投球回と関連指標を除外しました。");
                case RECOVERED -> warnings.add("一部の投球回を有効な投球回表記またはアウト数から補完しました。");
                case MISSING -> warnings.add("一部の投球回が不明です。");
                case MATCHED -> { }
            }
            if (stats.inningsStatus() == MlbPitchingStats.InningsStatus.RECOVERED) {
                issues.add(FetchIssue.RECOVERED_IP);
            }
            if (stats.incomplete()) {
                issues.add(FetchIssue.STAT_GAP);
                warnings.add("一部の投手成績が不明です。");
            }
            items.add(new MlbPitchingRankingItem(playerId, name, japanese(names.get(playerId), name, country),
                    age, position, side, throwSide, country, clubs, complete, stats));
        }
        // APIで全ページと一意なIDを検証済みのAllについて、変換後も全員を保持したことを確認します。
        return new MlbPitchingSeasonData(key, cache.now(), current, items, teams, List.copyOf(warnings),
                items.size() == rows.size(), issues);
    }

    private static <T> Map<Long, T> optional(Set<String> warnings, Set<FetchIssue> issues,
            FetchIssue issue, String label, Deadline deadline,
            Supplier<Map<Long, T>> call) {
        // 補助通信の失敗は警告とし、期限超過や割込みでは処理全体を中止します。
        try {
            return call.get();
        } catch (RuntimeException ex) {
            deadline.remaining();
            issues.add(issue);
            warnings.add(label + "の取得に失敗しました。");
            return Map.of();
        }
    }

    private static Map<Long, MlbPitchingTeamMembership> teams(Map<Long, JsonNode> master,
            Map<Long, JsonNode> reference, Set<String> warnings, Set<FetchIssue> issues) {
        // 年度当時と現行の正式名称が一致した球団だけロゴを許可します。
        Map<Long, MlbPitchingTeamMembership> teams = new HashMap<>();
        master.forEach((id, node) -> {
            String name = text(node, "name");
            String current = text(reference.get(id), "name");
            Integer league = getBattingStat(node.path("league"), "id");
            Integer division = getBattingStat(node.path("division"), "id");
            require(name != null && league != null && league > 0 && division != null && division > 0);
            if (current == null) {
                issues.add(FetchIssue.MEMBERSHIP);
                warnings.add("現行名称を照合できない球団があります。");
            }
            teams.put(id, new MlbPitchingTeamMembership(id, name, text(node, "abbreviation"), league, division,
                    current != null && normalized(name).equals(normalized(current))));
        });
        return teams;
    }

    private static String normalized(String name) {
        // 選手一覧と同様に空白と英字の大小の差を吸収します。
        return Normalizer.normalize(name, Normalizer.Form.NFC).strip().replaceAll("(?U)\\s+", " ")
                .toLowerCase(Locale.ROOT);
    }

    private static String text(JsonNode node, String field) {
        // 欠損時は表示用文字を入れず未取得のまま保持します。
        String value = node != null && node.path(field).isString() ? node.get(field).asString().strip() : "";
        return value.isEmpty() ? null : value;
    }

    private static String japanese(JsonNode node, String english, String country) {
        // 日本出身で漢字姓名の順序を確認できる場合だけ姓を先にします。
        String name = text(node, "fullName");
        String first = text(node, "firstName");
        String last = text(node, "lastName");
        if ("Japan".equals(country) && first != null && last != null && first.matches("\\p{IsHan}+")
                && last.matches("\\p{IsHan}+") && (last + " " + first).equals(text(node, "lastFirstName"))) {
            name = last + " " + first;
        }
        return name != null && !name.equals(english) && JAPANESE.matcher(name).find() ? name : null;
    }
}
