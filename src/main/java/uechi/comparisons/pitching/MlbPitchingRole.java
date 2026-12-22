package uechi.comparisons.pitching;

import java.util.OptionalInt;
import uechi.rankings.pitching.MlbPitchingSeasonData.GameType;

/**
 * 【ソースファイル名】
 * MlbPitchingRole.java
 *
 * 【概要】
 * 年度合算の登板経験から投手の役割と基準集団の最低アウト数を判定します。
 *
 * 【作成日】2026-12-22
 * 【最終更新日】2026-12-22
 *
 * @author masa
 * @version 1.0
 */
enum MlbPitchingRole {
    STARTER("先発主体"), RELIEVER("救援主体"), UNKNOWN("判定不能");

    final String label;

    MlbPitchingRole(String label) {
        // 役割と表示名を対応付けます。
        this.label = label;
    }

    static MlbPitchingRole of(Integer g, Integer gs) {
        // 不正な登板数を除き、先発数を拡張してから総登板数の半数と比較します。
        if (g == null || gs == null || g <= 0 || gs < 0 || gs > g) {
            return UNKNOWN;
        }
        return 2L * gs >= g ? STARTER : RELIEVER;
    }

    OptionalInt minimumOuts(int season, GameType type) {
        // ポストシーズンを短縮年度の特例より優先します。
        if (this == UNKNOWN) {
            return OptionalInt.empty();
        }
        boolean starter = this == STARTER;
        if (type == GameType.P) {
            return OptionalInt.of(starter ? 15 : 6);
        }
        if (season == 2020) {
            return OptionalInt.of(starter ? 120 : 36);
        }
        return OptionalInt.of(starter ? 300 : 90);
    }
}
