package uechi.rankings.hitting;

/**
 * 【ソースファイル名】
 * MlbHittingTeamMembership.java
 *
 * 【概要】
 * 対象年度の所属球団と、現行の球団ロゴを利用できるかを保持します。
 *
 * 【作成日】2026-12-17
 * 【最終更新日】2026-12-17
 *
 * @author masa
 * @version 1.0
 */
public record MlbHittingTeamMembership(long teamId, String name, String abbreviation,
        Integer leagueId, Integer divisionId, boolean logoAllowed) {}
