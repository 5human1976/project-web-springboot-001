package uechi;

import java.util.List;

/**
 * 【ソースファイル名】
 * MlbPostseasonSeries.java
 *
 * 【概要】
 * ポストシーズンの対戦カードと試合一覧を保持するクラスです。Home・Awayに依存しないチーム情報を保持します。
 *
 * 【作成日】2026-11-29
 * 【最終更新日】2026-11-29
 *
 * @author masa
 * @version 1.0
 */
public class MlbPostseasonSeries {
    private final int season;
    private final String apiSeriesId;
    private final String gameType;
    private final String leagueCode;
    private final String seriesDescription;
    private final Long team1Id;
    private final String team1Name;
    private final Long team2Id;
    private final String team2Name;
    private final List<MlbPostseasonGame> games;

    /**
     * 取得した表示用データを保持します。
     *
     * @param season 対象年度
     * @param apiSeriesId APIのシリーズ識別子
     * @param gameType ラウンドコード
     * @param leagueCode AL・NL・WSまたはUNKNOWN
     * @param seriesDescription シリーズの説明
     * @param team1Id 1番目のチームID。欠損時はnull
     * @param team1Name 1番目のチーム名
     * @param team2Id 2番目のチームID。欠損時はnull
     * @param team2Name 2番目のチーム名
     * @param games 外部から変更できない試合一覧
     */
    public MlbPostseasonSeries(int season,
            String apiSeriesId,
            String gameType,
            String leagueCode,
            String seriesDescription,
            Long team1Id,
            String team1Name,
            Long team2Id,
            String team2Name,
            List<MlbPostseasonGame> games) {
        // 引数の値を保持し、試合リストは外部から変更できない形で保存します。
        this.season = season;
        this.apiSeriesId = apiSeriesId;
        this.gameType = gameType;
        this.leagueCode = leagueCode;
        this.seriesDescription = seriesDescription;
        this.team1Id = team1Id;
        this.team1Name = team1Name;
        this.team2Id = team2Id;
        this.team2Name = team2Name;
        this.games = List.copyOf(games);
    }

    /**
     * 対象年度を返します。
     *
     * @return 対象年度
     */
    public int getSeason() {
        // 保持している値を返します。
        return season;
    }

    /**
     * APIのシリーズ識別子を返します。
     *
     * @return APIのシリーズ識別子
     */
    public String getApiSeriesId() {
        // 保持している値を返します。
        return apiSeriesId;
    }

    /**
     * ラウンドコードを返します。
     *
     * @return ラウンドコード
     */
    public String getGameType() {
        // 保持している値を返します。
        return gameType;
    }

    /**
     * AL・NL・WSまたはUNKNOWNを返します。
     *
     * @return AL・NL・WSまたはUNKNOWN
     */
    public String getLeagueCode() {
        // 保持している値を返します。
        return leagueCode;
    }

    /**
     * シリーズの説明を返します。
     *
     * @return シリーズの説明
     */
    public String getSeriesDescription() {
        // 保持している値を返します。
        return seriesDescription;
    }

    /**
     * 1番目のチームID。欠損時はnullを返します。
     *
     * @return 1番目のチームID。欠損時はnull
     */
    public Long getTeam1Id() {
        // 保持している値を返します。
        return team1Id;
    }

    /**
     * 1番目のチーム名を返します。
     *
     * @return 1番目のチーム名
     */
    public String getTeam1Name() {
        // 保持している値を返します。
        return team1Name;
    }

    /**
     * 2番目のチームID。欠損時はnullを返します。
     *
     * @return 2番目のチームID。欠損時はnull
     */
    public Long getTeam2Id() {
        // 保持している値を返します。
        return team2Id;
    }

    /**
     * 2番目のチーム名を返します。
     *
     * @return 2番目のチーム名
     */
    public String getTeam2Name() {
        // 保持している値を返します。
        return team2Name;
    }

    /**
     * 外部から変更できない試合一覧を返します。
     *
     * @return 外部から変更できない試合一覧
     */
    public List<MlbPostseasonGame> getGames() {
        // 保持している値を返します。
        return games;
    }
}
