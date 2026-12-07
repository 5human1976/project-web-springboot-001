package uechi;

import java.util.List;

/**
 * 【ソースファイル名】
 * MlbTeamGroup.java
 *
 * 【概要】
 * チーム一覧画面で球団をリーグ・地区ごとにまとめた表示情報を保持します。
 * 既知の分類に一致しない球団は分類不明のグループとして保持します。
 *
 * 【作成日】2026-12-07
 * 【最終更新日】2026-12-07
 *
 * @author masa
 * @version 1.0
 */
public class MlbTeamGroup {
    private final String leagueKey;
    private final String leagueName;
    private final String divisionKey;
    private final String divisionName;
    private final Integer leagueId;
    private final Integer divisionId;
    private final List<MlbTeamSummary> teams;

    /**
     * 画面の検索キー、分類名、球団情報をまとめて保持します。
     *
     * @param leagueKey 内部リーグ検索キー
     * @param leagueName リーグ表示名
     * @param divisionKey 内部地区検索キー
     * @param divisionName 地区表示名
     * @param leagueId リーグID。不明な分類ではnull
     * @param divisionId 地区ID。不明な分類ではnull
     * @param teams このグループに属する球団
     */
    public MlbTeamGroup(String leagueKey, String leagueName, String divisionKey, String divisionName,
            Integer leagueId, Integer divisionId, List<MlbTeamSummary> teams) {
        // 分類情報を保持し、球団リストを変更できない状態で格納します。
        this.leagueKey = leagueKey;
        this.leagueName = leagueName;
        this.divisionKey = divisionKey;
        this.divisionName = divisionName;
        this.leagueId = leagueId;
        this.divisionId = divisionId;
        this.teams = List.copyOf(teams);
    }

    /**
     * リーグの検索キーを返します。
     *
     * @return `AL`、`NL`または`unknown`
     */
    public String getLeagueKey() {
        // 保持しているリーグ検索キーを返します。
        return leagueKey;
    }

    /**
     * リーグ表示名を返します。
     *
     * @return リーグ表示名
     */
    public String getLeagueName() {
        // 保持しているリーグ表示名を返します。
        return leagueName;
    }

    /**
     * 地区の検索キーを返します。
     *
     * @return `west`、`central`、`east`または`unknown`
     */
    public String getDivisionKey() {
        // 保持している地区検索キーを返します。
        return divisionKey;
    }

    /**
     * 地区表示名を返します。
     *
     * @return 地区表示名
     */
    public String getDivisionName() {
        // 保持している地区表示名を返します。
        return divisionName;
    }

    /**
     * リーグIDを返します。
     *
     * @return リーグID。不明分類ではnull
     */
    public Integer getLeagueId() {
        // 保持しているリーグIDを返します。
        return leagueId;
    }

    /**
     * 地区IDを返します。
     *
     * @return 地区ID。不明分類ではnull
     */
    public Integer getDivisionId() {
        // 保持している地区IDを返します。
        return divisionId;
    }

    /**
     * グループ内の球団一覧を返します。
     *
     * @return 変更できない球団一覧
     */
    public List<MlbTeamSummary> getTeams() {
        // 保持している球団一覧を返します。
        return teams;
    }
}
