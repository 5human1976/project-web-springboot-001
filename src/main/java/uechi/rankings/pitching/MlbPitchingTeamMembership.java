package uechi.rankings.pitching;

/**
 * 【ソースファイル名】
 * MlbPitchingTeamMembership.java
 *
 * 【概要】
 * 対象年度の所属球団と、現行の球団ロゴを利用できるかを保持します。
 *
 * 【作成日】2026-12-18
 * 【最終更新日】2026-12-18
 *
 * @author masa
 * @version 1.0
 */
public record MlbPitchingTeamMembership(long teamId, String name, String abbreviation,
        Integer leagueId, Integer divisionId, boolean logoAllowed) {}
