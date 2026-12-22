package uechi.comparisons.pitching;

import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import uechi.rankings.pitching.*;
import uechi.rankings.pitching.MlbPitchingSeasonData.GameType;
import uechi.comparisons.pitching.MlbPitchingComparisonService.Deadline;
import uechi.comparisons.pitching.MlbPitchingComparisonResult.Notice;
import uechi.comparisons.pitching.MlbPitchingHistoryCache.*;

/**
 * 【ソースファイル名】
 * MlbPitchingHistoryService.java
 *
 * 【概要】
 * 投手の年度別履歴を取得し、移籍年度の合算値を一意に選択します。
 *
 * 【作成日】2026-12-22
 * 【最終更新日】2026-12-22
 *
 * @author masa
 * @version 1.0
 */
@Service
class MlbPitchingHistoryService {
    private final MlbPitchingRankingApiService api;
    private final MlbPitchingHistoryCache cache;
    private final Clock clock;

    @Autowired
    MlbPitchingHistoryService(MlbPitchingRankingApiService api, MlbPitchingHistoryCache cache) {
        // 通常の取得日時は標準時計から読み取り、試験では固定時刻に差し替えます。
        this(api, cache, Clock.systemUTC());
    }

    MlbPitchingHistoryService(MlbPitchingRankingApiService api, MlbPitchingHistoryCache cache, Clock clock) {
        // 年度取得と同じ通信基盤を通して投手履歴を管理します。
        this.api = api;
        this.cache = cache;
        this.clock = clock;
    }

    HistoryResult load(long id, GameType type, Deadline d) {
        // 選択年度が異なっても選手と区分ごとに履歴を共有します。
        var key = new Key(id, type);
        return cache.load(key, d, () -> fetch(key, d));
    }

    private History fetch(Key key, Deadline d) {
        // 共通期限を引き継ぎ、日本時間の現在年度までを取得します。
        var root = api.pitchingHistory(key.playerId(), key.gameType(), d.endNanos());
        int current = Year.now(clock.withZone(ZoneId.of("Asia/Tokyo"))).getValue();
        return parse(root, key, current, d);
    }

    History parse(JsonNode root, Key key, int current, Deadline d) {
        // 応答種別と年度履歴の件数を確認します。
        d.remaining();
        var blocks = root.path("stats");
        require(blocks.isArray() && blocks.size() == 1 && key.playerId() > 0);
        var block = blocks.path(0);
        var rows = block.path("splits");
        require("yearByYear".equals(block.path("type").path("displayName").asString(""))
                && "pitching".equals(block.path("group").path("displayName").asString(""))
                && rows.isArray() && (!block.has("totalSplits") || block.path("totalSplits").asInt(-1) == rows.size()));
        Map<Integer, List<JsonNode>> groups = new TreeMap<>();
        for (var row : rows) {
            // 別選手・別区分・未来年度を混入させず、対象外の過去年度だけ除外します。
            d.remaining();
            var id = row.path("player").path("id");
            String year = row.path("season").asString("");
            require(row.path("season").isString() && id.isIntegralNumber() && id.canConvertToLong()
                    && id.asLong() == key.playerId()
                    && row.path("sport").path("id").asInt(-1) == 1
                    && key.gameType().name().equals(row.path("gameType").asString(""))
                    && year.matches("[0-9]{4}") && Integer.parseInt(year) <= current);
            int season = Integer.parseInt(year);
            if (season >= 2000) {
                groups.computeIfAbsent(season, ignored -> new ArrayList<>()).add(row);
            }
        }

        // 合算行を一意に決定できない年は、未登板と区別して記録します。
        Map<Integer, MlbPitchingStats> seasons = new TreeMap<>();
        Set<Integer> invalid = new HashSet<>();
        List<Notice> notices = new ArrayList<>();
        groups.forEach((year, list) -> {
            d.remaining();
            JsonNode row = annual(list);
            if (row == null || !row.path("stat").isObject() || row.path("stat").isEmpty()) {
                invalid.add(year);
                notices.add(new Notice("HISTORY_GAP", key.playerId() + "/" + year,
                        year + "年の投手合算成績を確認できません。"));
            } else {
                var stats = MlbPitchingStats.parse(row.path("stat"));
                seasons.put(year, stats);
                // 投球回の矛盾で算出できない指標があっても、他の実績を維持します。
                if (stats.outs() == null) {
                    notices.add(new Notice("INNINGS", key.playerId() + "/" + year,
                            year + "年の投球回を確認できません。"));
                }
            }
        });
        d.remaining();
        return new History(seasons, invalid, clock.instant(), notices);
    }

    private static JsonNode annual(List<JsonNode> rows) {
        // 球団別の単独行と複数所属の合算行を識別し、重複や所属数の矛盾を除外します。
        JsonNode total = null;
        Set<Long> clubs = new HashSet<>();
        for (var row : rows) {
            var countNode = row.path("numTeams");
            if (row.has("numTeams") && (!countNode.isIntegralNumber() || !countNode.canConvertToInt())) {
                return null;
            }
            int count = countNode.asInt(1);
            var id = row.path("team").path("id");
            long club = id.isIntegralNumber() && id.canConvertToLong() ? id.asLong() : -1;
            if (count > 1 && !row.hasNonNull("team") && total == null) {
                total = row;
            } else if (count != 1 || club <= 0 || !clubs.add(club)) {
                return null;
            }
        }
        if (rows.size() == 1) {
            return rows.getFirst();
        }
        return total != null && total.path("numTeams").asInt() == clubs.size() ? total : null;
    }

    private static void require(boolean valid) {
        // 不正な応答を正常な空履歴として保持しないようにします。
        if (!valid) {
            throw new IllegalStateException("投手履歴の応答不整合");
        }
    }
}
