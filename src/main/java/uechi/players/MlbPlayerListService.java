package uechi.players;

import static uechi.players.MlbPlayerListApiService.*;

import java.text.Normalizer;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.MissingNode;
import uechi.MlbJsonUtils;
import uechi.players.MlbPlayerListCache.LoadResult;
import uechi.players.MlbPlayerSeasonData.Options;
import uechi.players.MlbPlayerSeasonData.TeamOption;

/**
 * 【ソースファイル名】
 * MlbPlayerListService.java
 *
 * 【概要】
 * 年度内に実際に出場した選手のプロフィール、所属球団、登録番号を一人ずつ統合します。
 *
 * 【作成日】2026-12-15
 * 【最終更新日】2026-12-16
 *
 * @author masa
 * @version 1.0
 */
@Service
public class MlbPlayerListService {
    private static final Logger LOG = LoggerFactory.getLogger(MlbPlayerListService.class);
    private static final List<String> POSITIONS = List.of("P", "C", "1B", "2B", "3B", "SS", "LF", "CF", "RF", "DH");
    private static final Pattern JAPANESE = Pattern.compile("[\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}]");
    private final MlbPlayerListApiService api;
    private final MlbPlayerListCache cache;

    public MlbPlayerListService(MlbPlayerListApiService api, MlbPlayerListCache cache) {
        // 通信処理と年度ごとの取得制御を別々に管理します。
        this.api = api;
        this.cache = cache;
    }

    /**
     * 対象年度の出場選手を取得し、有効な取得結果があれば再利用します。
     * @param season 2000年から日本時間の現在年までの年度
     * @return 取得状態と利用可能な選手情報
     * @throws IllegalArgumentException 対象外の年度の場合
     */
    public LoadResult getSeason(int season) {
        // 同一年度の進行中の要求を共有します。
        return cache.get(season, false, () -> loadSeason(season, null));
    }

    /**
     * 通常の有効期限や再取得抑止期間にかかわらず年度別情報を更新します。
     * @param season 対象年度
     * @return ホスト制限と更新成否を反映した取得結果
     * @throws IllegalArgumentException 対象外の年度の場合
     */
    public LoadResult refresh(int season) {
        // 手動更新でもホストの通信制限はAPI層で適用します。
        return cache.get(season, true, () -> loadSeason(season, null));
    }

    LoadResult forTeam(MlbPlayerSearchCondition condition, boolean manual) {
        // 保存済みの球団情報を先に検証し、初回だけ取得担当の要求内で球団を確認します。
        int year = condition.season();
        validateTeam(condition, cache.peek(year).data());
        var result = cache.get(year, manual, () -> loadSeason(year, condition));
        validateTeam(condition, result.data());
        return result;
    }

    static void validateTeam(MlbPlayerSearchCondition condition, MlbPlayerSeasonData data) {
        // 別の要求が取得した年度データも、現在の検索条件で判定します。
        if (condition.teamId() != null && data != null) {
            validateTeam(condition, data.options().teams().stream()
                    .filter(t -> t.id() == condition.teamId()).findFirst().orElse(null));
        }
    }

    private static void validateTeam(MlbPlayerSearchCondition condition, TeamOption team) {
        // 年度ごとの球団所属と矛盾する条件を取得失敗から区別します。
        if (team == null || !MlbPlayerListResult.clubMatches(condition.values(), team.leagueId(), team.divisionId())) {
            throw new MlbPlayerListCache.InvalidTeam();
        }
    }

    private MlbPlayerSeasonData loadSeason(int year, MlbPlayerSearchCondition condition) {
        // 年度ごとに処理途中のデータを隔離し、失敗時にも計測を終了します。
        long start = System.nanoTime();
        var work = new Assembly(year);
        LOG.info("{}年度 選手取得開始", year);
        try {
            return work.build(condition);
        } catch (Failure ex) {
            // 取得先のURLや応答本文を出さず、安全な失敗分類のみ記録します。
            LOG.error("{}年度 必須データの取得失敗 {}", year, ex.getMessage());
            throw ex;
        } finally {
            LOG.info("{}年度 取得終了 選手数={} 一意ID数={} API通信={}回 所要時間={}ms",
                    year, work.profiles.size(), work.appearances.size(), work.session.calls(),
                    (System.nanoTime() - start) / 1_000_000);
        }
    }

    /** 背番号と実位置を選手・球団の組ごとに集約します。 */
    private static final class Membership {
        final Set<String> positions = new LinkedHashSet<>();
        final Set<String> confirmed = new LinkedHashSet<>();
        final Set<String> references = new LinkedHashSet<>();

        void add(StatRow row) {
            // 打撃欄の位置や投手の主分類を実際の守備位置として流用しません。
            if ("pitching".equals(row.group())) {
                positions.add("P");
            } else if ("fielding".equals(row.group()) && row.position() != null && POSITIONS.contains(row.position())) {
                positions.add(row.position());
            }
        }
    }

    /** 年度取得中に限りJSONと中間結果を保持します。 */
    private final class Assembly {
        final int year;
        final int current = cache.currentYear();
        final MlbPlayerListApiService.Session session = api.new Session();
        final Map<Long, Map<Long, Membership>> appearances = new LinkedHashMap<>();
        final Map<Long, JsonNode> profiles = new LinkedHashMap<>();
        final Set<String> warnings = new LinkedHashSet<>();
        Map<Long, TeamOption> teams;
        Map<Long, TeamOption> currentTeams;

        Assembly(int year) {
            this.year = year;
        }

        MlbPlayerSeasonData build(MlbPlayerSearchCondition condition) {
            // 必須応答を先に検証し、出場者の集合をプロフィール登録者とは独立に作成します。
            teams = session.teams(year);
            if (condition != null) {
                validateTeam(condition, teams.get(condition.teamId()));
            }
            profiles.putAll(session.players(year, false));
            var regular = group(session.stats(year, GameType.R));
            var post = group(session.stats(year, GameType.P));
            require(year == current || !regular.isEmpty());
            require(appearances.isEmpty() || !profiles.isEmpty());

            // 不足プロフィールと日本語名は出場者IDだけを基準に補完します。
            List<Long> missing = appearances.keySet().stream().filter(i -> !profiles.containsKey(i)
                    || text(profiles.get(i), "fullName") == null).toList();
            batches(missing, null, profiles::putAll);
            Map<Long, JsonNode> japanese = optional("日本語名", () -> session.players(year, true));
            currentTeams = year == current ? teams : optional("現行球団名", () -> session.teams(current));

            // 全レギュラー出場者の履歴とポストシーズン限定・所属差異のある選手を確認します。
            merge(regular, GameType.R, new ArrayList<>(regular.keySet()));
            List<Long> additional = post.keySet().stream().filter(i -> !regular.containsKey(i)
                    || needsDetails(post.get(i), appearances.get(i).keySet())).toList();
            merge(post, GameType.P, additional);
            loadNumbers();

            // キャッシュには検証済みの値と選択肢だけを渡します。
            var players = new ArrayList<MlbPlayerListItem>();
            Map<String, String> countries = new LinkedHashMap<>();
            Set<String> primary = new LinkedHashSet<>();
            Set<String> played = new LinkedHashSet<>();
            appearances.forEach((id, clubs) -> {
                var memberships = clubs.entrySet().stream().map(e -> membership(e.getKey(), e.getValue()))
                        .sorted(Comparator.comparing(MlbPlayerTeamMembership::teamName,
                                Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER))
                                .thenComparingLong(MlbPlayerTeamMembership::teamId)).toList();
                var item = profile(id, profiles.get(id), japanese.get(id), memberships, year);
                players.add(item);
                if (item.primaryPosition() != null) {
                    primary.add(item.primaryPosition());
                }
                played.addAll(item.playedPositions());
                if (item.birthCountry() != null) {
                    String key = canonicalCountry(item.birthCountry());
                    countries.put(key, countryLabel(key));
                }
            });
            var options = new Options(List.copyOf(teams.values()), List.copyOf(primary),
                    List.copyOf(orderedPositions(played)), countries);
            return new MlbPlayerSeasonData(year, cache.now(), players, List.copyOf(warnings),
                    warnings.isEmpty(), current, options);
        }

        private Map<Long, List<StatRow>> group(List<StatRow> rows) {
            // 出場数が正なら、球団や実位置が未確定でも選手IDを残します。
            Map<Long, List<StatRow>> grouped = new LinkedHashMap<>();
            for (var row : rows) {
                if (row.games() > 0) {
                    grouped.computeIfAbsent(row.player(), k -> new ArrayList<>()).add(row);
                    appearances.computeIfAbsent(row.player(), k -> new LinkedHashMap<>());
                }
            }
            return grouped;
        }

        private boolean needsDetails(List<StatRow> rows, Set<Long> regularTeams) {
            // 区分間で球団が異なる場合も、合算表示だけに依存せず再照合します。
            return rows.stream().anyMatch(row -> row.teamCount() > 1 || row.team() == null
                    || !regularTeams.contains(row.team()));
        }

        private <T> Map<Long, T> optional(String label, Supplier<Map<Long, T>> call) {
            // 次の補助取得を省略する時点で警告を記録し、未取得分のある年度を部分取得として扱います。
            if (session.stopped()) {
                warnings.add("通信制限または取得期限により一部の情報を取得できません。");
                return Map.of();
            }
            try {
                return call.get();
            } catch (Failure ex) {
                if (Thread.currentThread().isInterrupted()) {
                    throw ex;
                }
                LOG.warn("{}年度 補助API失敗 {} {}", year, label, ex.getMessage());
                warnings.add(label + "の取得に失敗しました。");
                return Map.of();
            }
        }

        private void batches(List<Long> ids, GameType type, Consumer<Map<Long, JsonNode>> consume) {
            // 250人単位で補完し、通信停止時の未取得判定は各回のoptionalに委ねます。
            LOG.debug("{}年度 補完対象 {} {}人", year, type == null ? "基本情報" : type, ids.size());
            for (int i = 0; i < ids.size(); i += 250) {
                var batch = ids.subList(i, Math.min(i + 250, ids.size()));
                var result = optional(type == null ? "不足プロフィール" : "所属・登録履歴",
                        () -> session.people(batch, year, type));
                consume.accept(result);
            }
        }

        private void merge(Map<Long, List<StatRow>> rows, GameType type, List<Long> ids) {
            // 単独球団の行を先に確定し、合算行の代表球団は根拠として使用しません。
            rows.forEach((id, list) -> list.stream().filter(r -> r.teamCount() == 1 && r.team() != null
                    && teams.containsKey(r.team())).forEach(this::addRow));
            Set<Long> checked = new HashSet<>();
            batches(ids, type, details -> details.forEach((id, person) -> {
                try {
                    resolve(rows.get(id), id, person);
                    checked.add(id);
                } catch (Failure ex) {
                    if (warnings.add("球団別の出場実績を照合できない選手がいます。")) {
                        LOG.error("{}年度 球団別成績の構造または出場実績が一致しません。", year);
                    }
                }
            }));

            // 補完できなかった合算行は球団を推測せず、正常キャッシュの更新を防止します。
            rows.forEach((id, list) -> {
                if (!checked.contains(id) && list.stream().anyMatch(row -> row.teamCount() > 1
                        || row.team() == null || !teams.containsKey(row.team()))) {
                    warnings.add("所属球団の一部を確認できません。");
                }
            });
        }

        private void addRow(StatRow row) {
            // 年度マスタに存在する実出場球団に限り、位置を追加します。
            appearances.get(row.player()).computeIfAbsent(row.team(), k -> new Membership()).add(row);
        }

        private void resolve(List<StatRow> source, long player, JsonNode person) {
            // 合算のない球団別行を同じ群・同じ守備位置の出場数と照合します。
            List<StatRow> details = new ArrayList<>();
            for (JsonNode group : array(person, "stats")) {
                String name = text(group.path("group"), "displayName");
                require(name != null);
                for (JsonNode split : array(group, "splits")) {
                    StatRow row = stat(split, year, name, player);
                    if (row.games() > 0 && row.team() != null && row.teamCount() == 1) {
                        require(teams.containsKey(row.team()));
                        details.add(row);
                    }
                }
            }
            Set<Long> verified = new HashSet<>();
            for (StatRow row : source) {
                List<StatRow> matching = details.stream().filter(d -> row.group().equals(d.group())
                        && (!"fielding".equals(row.group()) || row.position() == null
                        || Objects.equals(row.position(), d.position()))).toList();
                Set<Long> clubs = matching.stream().map(StatRow::team).collect(Collectors.toSet());
                require(!clubs.isEmpty() && (row.teamCount() == 0 || clubs.size() == row.teamCount()));
                require(row.team() == null || clubs.contains(row.team()));
                require(matching.stream().mapToLong(StatRow::games).sum() == row.games());
                verified.addAll(clubs);
            }

            // 余分な球団を排除し、すべての照合が完了した後で関連付けます。
            require(details.stream().allMatch(r -> verified.contains(r.team())));
            details.forEach(this::addRow);
            if (person.has("rosterEntries")) {
                for (JsonNode entry : array(person, "rosterEntries")) {
                    readNumber(appearances.get(player), entry);
                }
            }
        }

        private void readNumber(Map<Long, Membership> clubs, JsonNode entry) {
            // 所属が確認できた球団についてのみ、年度と重なる登録期間の番号を参考にします。
            Membership club = clubs.get(id(entry.path("team").path("id")));
            LocalDate start = date(text(entry, "startDate"));
            LocalDate end = date(text(entry, "endDate"));
            String number = text(entry, "jerseyNumber");
            if (club == null || start == null || start.getYear() > year || number == null
                    || !number.matches("[0-9]+")) {
                return;
            }
            if (end == null ? !entry.hasNonNull("endDate") && entry.path("isActive").asBoolean(false)
                    : !end.isBefore(start) && end.getYear() >= year) {
                club.references.add(number);
            }
        }

        private void loadNumbers() {
            // 出場球団ごとに一度だけ年度別ロスターを取得し、登録履歴だけの番号と区別します。
            Set<Long> teamIds = new LinkedHashSet<>();
            appearances.values().forEach(clubs -> teamIds.addAll(clubs.keySet()));
            for (long team : teamIds) {
                // 最後の球団まで取得できた場合と、途中で通信を停止した場合を区別します。
                Map<Long, Set<String>> roster = optional("年度別ロスター", () -> session.roster(team, year));
                roster.forEach((player, numbers) -> {
                    Map<Long, Membership> clubs = appearances.get(player);
                    if (clubs != null && clubs.containsKey(team)) {
                        Membership club = clubs.get(team);
                        club.confirmed.addAll(numbers);
                        // ロスターと履歴が全く一致しない場合は番号変更と断定せずロスターを優先します。
                        if (Collections.disjoint(numbers, club.references)) {
                            club.references.clear();
                        } else {
                            club.references.removeAll(numbers);
                        }
                    }
                });
            }
        }

        private MlbPlayerTeamMembership membership(long id, Membership club) {
            // 実出場日が不明な場合は登録日を代入せず、現行名との完全一致でロゴ可否を決定します。
            TeamOption team = teams.get(id);
            TeamOption reference = currentTeams.get(id);
            boolean logo = reference != null && reference.name() != null && team.name() != null
                    && normalized(team.name()).equals(normalized(reference.name()));
            var numbers = new LinkedHashSet<>(club.confirmed);
            numbers.addAll(club.references);
            return new MlbPlayerTeamMembership(id, team.name(), team.abbreviation(), team.leagueId(),
                    team.divisionId(), List.copyOf(numbers), orderedPositions(club.positions),
                    null, null, logo, club.references);
        }
    }

    private static String normalized(String value) {
        // 正式名称の表記上の空白と大文字小文字の差だけを吸収します。
        return Normalizer.normalize(value, Normalizer.Form.NFC).strip().replaceAll("(?U)\\s+", " ")
                .toLowerCase(Locale.ROOT);
    }

    private static Set<String> orderedPositions(Set<String> positions) {
        // APIの応答順に依存しない位置順で保持します。
        var ordered = new LinkedHashSet<>(POSITIONS);
        ordered.retainAll(positions);
        return ordered;
    }

    private static MlbPlayerListItem profile(long id, JsonNode english, JsonNode japanese,
            List<MlbPlayerTeamMembership> clubs, int year) {
        // 英語情報の不足時にも出場者を一覧に残し、対象年度末を基準に換算します。
        JsonNode node = english == null ? MissingNode.getInstance() : english;
        String name = text(node, "fullName");
        String country = text(node, "birthCountry");
        String birth = text(node, "birthDate");
        Integer age = MlbJsonUtils.calculateAge(birth, LocalDate.of(year, 12, 31));
        Integer weight = MlbJsonUtils.getBattingStat(node, "weight");
        String primary = text(node.path("primaryPosition"), "abbreviation");
        if (primary == null && "Y".equals(text(node.path("primaryPosition"), "code"))) {
            primary = "TWP";
        }
        Set<String> positions = new LinkedHashSet<>();
        clubs.forEach(club -> positions.addAll(club.playedPositions()));
        return new MlbPlayerListItem(id, name, japaneseName(japanese, name, country),
                age == null ? null : date(birth), age, primary, orderedPositions(positions),
                side(node.path("batSide")), side(node.path("pitchHand")),
                MlbJsonUtils.convertHeightToCm(text(node, "height")),
                weight == null || weight <= 0 ? null : MlbJsonUtils.convertWeightToKg(weight), country, clubs);
    }

    private static String side(JsonNode value) {
        // 投打とも両利きを含む既知のコードだけを保持します。
        String code = text(value, "code");
        return code != null && List.of("R", "L", "S").contains(code) ? code : null;
    }

    private static LocalDate date(String value) {
        // 存在しない日付は未設定として扱います。
        try {
            return value == null ? null : LocalDate.parse(value);
        } catch (DateTimeParseException ex) {
            return null;
        }
    }

    private static String japaneseName(JsonNode node, String english, String country) {
        // 日本語文字のない名前や同一の英語表記を重複して保持しないようにします。
        if (node == null) {
            return null;
        }
        String name = text(node, "fullName");
        String first = text(node, "firstName");
        String last = text(node, "lastName");
        String reversed = text(node, "lastFirstName");
        if ("Japan".equals(country) && first != null && last != null && first.matches("\\p{IsHan}+")
                && last.matches("\\p{IsHan}+") && (last + " " + first).equals(reversed)) {
            name = reversed;
        }
        return name != null && !name.equals(english) && JAPANESE.matcher(name).find() ? name : null;
    }

    static String canonicalCountry(String value) {
        // 出生国・地域の別名だけを統合し、未定義の原文を維持します。
        return switch (value) {
            case "VEN" -> "Venezuela";
            case "DOM" -> "Dominican Republic";
            case "MEX" -> "Mexico";
            case "South Korea" -> "Republic of Korea";
            default -> value;
        };
    }

    static String countryLabel(String country) {
        // 調査済みの出生国・地域を日本語候補に変換します。
        return switch (country) {
            case "USA" -> "アメリカ";
            case "Japan" -> "日本";
            case "Dominican Republic" -> "ドミニカ共和国";
            case "Venezuela" -> "ベネズエラ";
            case "Mexico" -> "メキシコ";
            case "Republic of Korea" -> "韓国";
            case "Taiwan" -> "台湾";
            case "China" -> "中国";
            case "Puerto Rico" -> "プエルトリコ";
            case "Cuba" -> "キューバ";
            case "Colombia" -> "コロンビア";
            case "Canada" -> "カナダ";
            case "Panama" -> "パナマ";
            case "Aruba" -> "アルバ";
            case "Australia" -> "オーストラリア";
            case "Bahamas" -> "バハマ";
            case "Belgium" -> "ベルギー";
            case "Curacao" -> "キュラソー";
            case "England" -> "イングランド";
            case "Germany" -> "ドイツ";
            case "Honduras" -> "ホンジュラス";
            case "Italy" -> "イタリア";
            case "Jamaica" -> "ジャマイカ";
            case "Nicaragua" -> "ニカラグア";
            case "Peru" -> "ペルー";
            case "Philippines" -> "フィリピン";
            case "Portugal" -> "ポルトガル";
            case "South Africa" -> "南アフリカ";
            case "United Kingdom" -> "イギリス";
            case "Vietnam" -> "ベトナム";
            case "U.S. Virgin Islands" -> "米領バージン諸島";
            case "Brazil" -> "ブラジル";
            case "Netherlands" -> "オランダ";
            case "Saudi Arabia" -> "サウジアラビア";
            case "Lithuania" -> "リトアニア";
            case "Slovakia" -> "スロバキア";
            default -> country;
        };
    }
}
