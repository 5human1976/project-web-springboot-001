package uechi;

/**
 * 【ソースファイル名】
 * MlbPostseasonGame.java
 *
 * 【概要】
 * ポストシーズンの1試合の日時・対戦チーム・得点を保持するクラスです。
 *
 * 【作成日】2026-11-29
 * 【最終更新日】2026-11-29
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
}
