package uechi;

/**
 * 【ソースファイル名】
 * MlbPostseasonGame.java
 *
 * 【概要】
 * ポストシーズンの1試合の日時・対戦チーム・得点を保持するクラスです。
 * 勝者フラグの欠損とfalseを区別し、勝敗集計に必要な終了状態とシリーズ形式を保持します。
 *
 * 【作成日】2026-11-29
 * 【最終更新日】2026-11-30
 *
 * @author masa
 * @version 1.0
 */
public class MlbPostseasonGame {
    private final long gamePk;
    private final Integer seriesGameNumber;
    private final String gameDate;
    private final String gameDateJst;
    private final String status;
    private final Long awayTeamId;
    private final String awayTeamName;
    private final Integer awayScore;
    private final Long homeTeamId;
    private final String homeTeamName;
    private final Integer homeScore;
    private final Boolean awayIsWinner;
    private final Boolean homeIsWinner;
    private final boolean completed;
    private final Integer gamesInSeries;

    /**
     * 取得した表示用データを保持します。
     *
     * @param gamePk 試合識別ID
     * @param seriesGameNumber シリーズ内の試合番号。欠損時はnull
     * @param gameDate UTC開始日時
     * @param gameDateJst 日本時間の開始日時
     * @param status 試合の状態
     * @param awayTeamId AwayチームID。欠損時はnull
     * @param awayTeamName Awayチーム名
     * @param awayScore Away得点。欠損時はnull
     * @param homeTeamId HomeチームID。欠損時はnull
     * @param homeTeamName Homeチーム名
     * @param homeScore Home得点。欠損時はnull
     */
    public MlbPostseasonGame(long gamePk,
            Integer seriesGameNumber,
            String gameDate,
            String gameDateJst,
            String status,
            Long awayTeamId,
            String awayTeamName,
            Integer awayScore,
            Long homeTeamId,
            String homeTeamName,
            Integer homeScore) {
        // 既存の呼び出しでは集計用情報を推測せず、欠損として保持します。
        this(gamePk, seriesGameNumber, gameDate, gameDateJst, status, awayTeamId, awayTeamName,
                awayScore, homeTeamId, homeTeamName, homeScore, null, null, false, null);
    }

    /**
     * 表示用データと勝敗集計に必要な試合情報を保持します。
     *
     * @param gamePk 試合識別ID
     * @param seriesGameNumber シリーズ内の試合番号
     * @param gameDate UTC開始日時
     * @param gameDateJst 日本時間の開始日時
     * @param status 表示用の試合状態
     * @param awayTeamId AwayチームID
     * @param awayTeamName Awayチーム名
     * @param awayScore Away得点
     * @param homeTeamId HomeチームID
     * @param homeTeamName Homeチーム名
     * @param homeScore Home得点
     * @param awayIsWinner Away勝者フラグ。欠損・不正型はnull
     * @param homeIsWinner Home勝者フラグ。欠損・不正型はnull
     * @param completed 終了状態の各項目がFinal・Fに一致する場合はtrue
     * @param gamesInSeries APIが返したシリーズ最大試合数。欠損・不正型はnull
     */
    public MlbPostseasonGame(long gamePk, Integer seriesGameNumber, String gameDate, String gameDateJst,
            String status, Long awayTeamId, String awayTeamName, Integer awayScore,
            Long homeTeamId, String homeTeamName, Integer homeScore, Boolean awayIsWinner,
            Boolean homeIsWinner, boolean completed, Integer gamesInSeries) {
        // 引数で受け取った試合の日時・対戦チーム・得点を保持します。
        this.gamePk = gamePk;
        this.seriesGameNumber = seriesGameNumber;
        this.gameDate = gameDate;
        this.gameDateJst = gameDateJst;
        this.status = status;
        this.awayTeamId = awayTeamId;
        this.awayTeamName = awayTeamName;
        this.awayScore = awayScore;
        this.homeTeamId = homeTeamId;
        this.homeTeamName = homeTeamName;
        this.homeScore = homeScore;
        this.awayIsWinner = awayIsWinner;
        this.homeIsWinner = homeIsWinner;
        this.completed = completed;
        this.gamesInSeries = gamesInSeries;
    }

    /**
     * 試合識別IDを返します。
     *
     * @return 試合識別ID
     */
    public long getGamePk() {
        // 保持している値を返します。
        return gamePk;
    }

    /**
     * シリーズ内の試合番号。欠損時はnullを返します。
     *
     * @return シリーズ内の試合番号。欠損時はnull
     */
    public Integer getSeriesGameNumber() {
        // 保持している値を返します。
        return seriesGameNumber;
    }

    /**
     * UTC開始日時を返します。
     *
     * @return UTC開始日時
     */
    public String getGameDate() {
        // 保持している値を返します。
        return gameDate;
    }

    /**
     * 日本時間の開始日時を返します。
     *
     * @return 日本時間の開始日時
     */
    public String getGameDateJst() {
        // 保持している値を返します。
        return gameDateJst;
    }

    /**
     * 試合の状態を返します。
     *
     * @return 試合の状態
     */
    public String getStatus() {
        // 保持している値を返します。
        return status;
    }

    /**
     * AwayチームID。欠損時はnullを返します。
     *
     * @return AwayチームID。欠損時はnull
     */
    public Long getAwayTeamId() {
        // 保持している値を返します。
        return awayTeamId;
    }

    /**
     * Awayチーム名を返します。
     *
     * @return Awayチーム名
     */
    public String getAwayTeamName() {
        // 保持している値を返します。
        return awayTeamName;
    }

    /**
     * Away得点。欠損時はnullを返します。
     *
     * @return Away得点。欠損時はnull
     */
    public Integer getAwayScore() {
        // 保持している値を返します。
        return awayScore;
    }

    /**
     * HomeチームID。欠損時はnullを返します。
     *
     * @return HomeチームID。欠損時はnull
     */
    public Long getHomeTeamId() {
        // 保持している値を返します。
        return homeTeamId;
    }

    /**
     * Homeチーム名を返します。
     *
     * @return Homeチーム名
     */
    public String getHomeTeamName() {
        // 保持している値を返します。
        return homeTeamName;
    }

    /**
     * Home得点。欠損時はnullを返します。
     *
     * @return Home得点。欠損時はnull
     */
    public Integer getHomeScore() {
        // 保持している値を返します。
        return homeScore;
    }

    /**
     * Awayの勝者フラグを返します。
     * @return 勝者フラグ。欠損・不正型はnull
     */
    public Boolean getAwayIsWinner() {
        // falseと欠損を区別して返します。
        return awayIsWinner;
    }

    /**
     * Homeの勝者フラグを返します。
     * @return 勝者フラグ。欠損・不正型はnull
     */
    public Boolean getHomeIsWinner() {
        // falseと欠損を区別して返します。
        return homeIsWinner;
    }

    /**
     * 集計対象にできる終了状態かを返します。
     * @return 終了状態の各項目が一致する場合はtrue
     */
    public boolean isCompleted() {
        // 解析時に確認した終了状態を返します。
        return completed;
    }

    /**
     * APIが返したシリーズ最大試合数を返します。
     * @return 最大試合数。欠損・不正型はnull
     */
    public Integer getGamesInSeries() {
        // 形式の整合性確認に使用する試合数を返します。
        return gamesInSeries;
    }
}
