package uechi;

import java.util.Objects;

/**
 * 【ソースファイル名】
 * MlbTeamSummary.java
 *
 * 【概要】
 * 球団一覧画面で使用するMLB球団の基本情報を保持します。
 * チーム詳細画面用のMlbTeamProfileとは異なり、リーグ・地区・年度情報も保持します。
 *
 * 【作成日】2026-12-07
 * 【最終更新日】2026-12-07
 *
 * @author masa
 * @version 1.0
 */
public class MlbTeamSummary {
    private final long teamId;
    private final String name;
    private final String teamName;
    private final String shortName;
    private final String abbreviation;
    private final int leagueId;
    private final String leagueName;
    private final int divisionId;
    private final String divisionName;
    private final String venueName;
    private final String locationName;
    private final Integer season;
    private final Boolean active;

    /**
     * 球団一覧で表示・分類に使用する情報を保持します。
     *
     * @param teamId 正の球団識別ID
     * @param name 球団正式名称
     * @param teamName 球団愛称
     * @param shortName 球団短縮名称
     * @param abbreviation 球団略称
     * @param leagueId リーグID
     * @param leagueName リーグ名称
     * @param divisionId 地区ID
     * @param divisionName 地区名称
     * @param venueName 本拠地球場名
     * @param locationName 都市・地域名
     * @param season API応答の対象年度。未取得の場合はnull
     * @param active 活動状態。未取得の場合はnull
     */
    public MlbTeamSummary(long teamId, String name, String teamName, String shortName, String abbreviation,
            int leagueId, String leagueName, int divisionId, String divisionName, String venueName,
            String locationName, Integer season, Boolean active) {
        // APIから取得した識別子と画面表示情報を保持します。
        this.teamId = teamId;
        this.name = name;
        this.teamName = teamName;
        this.shortName = shortName;
        this.abbreviation = abbreviation;
        this.leagueId = leagueId;
        this.leagueName = leagueName;
        this.divisionId = divisionId;
        this.divisionName = divisionName;
        this.venueName = venueName;
        this.locationName = locationName;
        this.season = season;
        this.active = active;
    }

    /**
     * 球団識別IDを返します。
     *
     * @return 球団識別ID
     */
    public long getTeamId() {
        // 保持している球団識別IDを返します。
        return teamId;
    }

    /**
     * 球団正式名称を返します。
     *
     * @return 球団正式名称
     */
    public String getName() {
        // 保持している球団正式名称を返します。
        return name;
    }

    /**
     * 球団愛称を返します。
     *
     * @return 球団愛称
     */
    public String getTeamName() {
        // 保持している球団愛称を返します。
        return teamName;
    }

    /**
     * 球団短縮名称を返します。
     *
     * @return 球団短縮名称
     */
    public String getShortName() {
        // 保持している球団短縮名称を返します。
        return shortName;
    }

    /**
     * 球団略称を返します。
     *
     * @return 球団略称
     */
    public String getAbbreviation() {
        // 保持している球団略称を返します。
        return abbreviation;
    }

    /**
     * リーグIDを返します。
     *
     * @return リーグID
     */
    public int getLeagueId() {
        // 保持しているリーグIDを返します。
        return leagueId;
    }

    /**
     * リーグ名称を返します。
     *
     * @return リーグ名称
     */
    public String getLeagueName() {
        // 保持しているリーグ名称を返します。
        return leagueName;
    }

    /**
     * 地区IDを返します。
     *
     * @return 地区ID
     */
    public int getDivisionId() {
        // 保持している地区IDを返します。
        return divisionId;
    }

    /**
     * 地区名称を返します。
     *
     * @return 地区名称
     */
    public String getDivisionName() {
        // 保持している地区名称を返します。
        return divisionName;
    }

    /**
     * 本拠地球場名を返します。
     *
     * @return 本拠地球場名
     */
    public String getVenueName() {
        // 保持している本拠地球場名を返します。
        return venueName;
    }

    /**
     * 都市・地域名を返します。
     *
     * @return 都市・地域名
     */
    public String getLocationName() {
        // 保持している都市・地域名を返します。
        return locationName;
    }

    /**
     * API応答の対象年度を返します。
     *
     * @return 対象年度。取得できない場合はnull
     */
    public Integer getSeason() {
        // 保持している対象年度を返します。
        return season;
    }

    /**
     * API応答の活動状態を返します。
     *
     * @return 活動状態。取得できない場合はnull
     */
    public Boolean getActive() {
        // 保持している活動状態を返します。
        return active;
    }

    /**
     * 別の球団情報と全項目が一致するか確認します。
     *
     * @param other 比較する球団情報
     * @return 全項目が一致する場合はtrue
     */
    public boolean hasSameValues(MlbTeamSummary other) {
        // 必須識別情報と任意表示情報を含む全フィールドを比較します。
        return other != null && teamId == other.teamId && leagueId == other.leagueId
                && divisionId == other.divisionId && Objects.equals(name, other.name)
                && Objects.equals(teamName, other.teamName) && Objects.equals(shortName, other.shortName)
                && Objects.equals(abbreviation, other.abbreviation) && Objects.equals(leagueName, other.leagueName)
                && Objects.equals(divisionName, other.divisionName) && Objects.equals(venueName, other.venueName)
                && Objects.equals(locationName, other.locationName) && Objects.equals(season, other.season)
                && Objects.equals(active, other.active);
    }
}
