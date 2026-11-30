package uechi;

import java.util.List;

/**
 * 【ソースファイル名】
 * MlbPostseasonSeries.java
 *
 * 【概要】
 * ポストシーズンの対戦カードと試合一覧を保持するクラスです。Home・Awayに依存しないチーム情報を保持します。
 * 確認済みの勝数と集計の不明状態、確定できたシリーズ勝者を画面へ渡します。
 *
 * 【作成日】2026-11-29
 * 【最終更新日】2026-11-30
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
    private final int team1Wins;
    private final int team2Wins;
    private final Long winnerTeamId;
    private final String winnerTeamName;
    private final boolean resultsUncertain;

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
        // 既存の呼び出しでは勝敗を推測せず、未確定の集計結果として保持します。
        this(season, apiSeriesId, gameType, leagueCode, seriesDescription, team1Id, team1Name,
                team2Id, team2Name, games, 0, 0, null, null, true);
    }

    /**
     * 対戦カード、試合一覧、確認済みの勝数と勝者の判定結果を保持します。
     *
     * @param season 対象年度
     * @param apiSeriesId シリーズ識別子
     * @param gameType ラウンドコード
     * @param leagueCode リーグ分類
     * @param seriesDescription シリーズ名
     * @param team1Id 1番目のチームID
     * @param team1Name 1番目のチーム名
     * @param team2Id 2番目のチームID
     * @param team2Name 2番目のチーム名
     * @param games 表示順の試合一覧
     * @param team1Wins 1番目のチームの確認済み勝数
     * @param team2Wins 2番目のチームの確認済み勝数
     * @param winnerTeamId 確定した勝者ID。未確定時はnull
     * @param winnerTeamName 確定した勝者名。未確定時はnull
     * @param resultsUncertain 集計に不明・矛盾がある場合はtrue
     */
    public MlbPostseasonSeries(int season, String apiSeriesId, String gameType, String leagueCode,
            String seriesDescription, Long team1Id, String team1Name, Long team2Id, String team2Name,
            List<MlbPostseasonGame> games, int team1Wins, int team2Wins, Long winnerTeamId,
            String winnerTeamName, boolean resultsUncertain) {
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
        this.team1Wins = team1Wins;
        this.team2Wins = team2Wins;
        this.winnerTeamId = winnerTeamId;
        this.winnerTeamName = winnerTeamName;
        this.resultsUncertain = resultsUncertain;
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

    /**
     * 1番目のチームの確認済み勝数を返します。
     * @return 確認済み勝数
     */
    public int getTeam1Wins() {
        // チームIDで集計した勝数を返します。
        return team1Wins;
    }

    /**
     * 2番目のチームの確認済み勝数を返します。
     * @return 確認済み勝数
     */
    public int getTeam2Wins() {
        // チームIDで集計した勝数を返します。
        return team2Wins;
    }

    /**
     * 確定したシリーズ勝者IDを返します。
     * @return 勝者ID。未確定時はnull
     */
    public Long getWinnerTeamId() {
        // 勝者を確定できた場合だけIDを返します。
        return winnerTeamId;
    }

    /**
     * 確定したシリーズ勝者名を返します。
     * @return 勝者名。未確定時はnull
     */
    public String getWinnerTeamName() {
        // 勝者IDと同じチームの名前を返します。
        return winnerTeamName;
    }

    /**
     * シリーズ勝者が確定したかを返します。
     * @return 勝者IDが設定済みの場合はtrue
     */
    public boolean isWinnerConfirmed() {
        // 確認済み勝数と勝者の確定を区別して返します。
        return winnerTeamId != null;
    }

    /**
     * 集計に不明・矛盾があるかを返します。
     * @return 未終了・欠損・矛盾などを検出した場合はtrue
     */
    public boolean isResultsUncertain() {
        // 勝数が確認済みの範囲に限られることを返します。
        return resultsUncertain;
    }
}
