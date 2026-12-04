package uechi;

import java.util.List;

/**
 * 【ソースファイル名】
 * MlbPostseasonBracket.java
 *
 * 【概要】
 * ポストシーズンのトーナメント配置、接続線、優勝チームの表示情報を保持します。
 *
 * 【作成日】2026-12-04
 * 【最終更新日】2026-12-04
 *
 * @author masa
 * @version 1.0
 * @param cards グリッドに配置した対戦カード
 * @param connections 根拠が確認できた接続線
 * @param unplaced シリーズ別試合一覧にのみ表示するシリーズ
 * @param championName 確定したワールドシリーズ優勝チーム名
 */
public record MlbPostseasonBracket(List<Card> cards, List<Connection> connections,
        List<MlbPostseasonSeries> unplaced, String championName) {

    /**
     * 【ソースファイル名】
     * MlbPostseasonBracket.java
     *
     * 【概要】
     * 対戦カードのグリッド位置と強調表示する勝者IDを保持します。
     *
     * 【作成日】2026-12-04
     * 【最終更新日】2026-12-04
     *
     * @author masa
     * @version 1.0
     * @param series 表示するシリーズ
     * @param column CSSグリッドの列番号
     * @param row CSSグリッドの行番号
     * @param rowSpan 対戦カードのグリッド上の行数
     * @param winnerId 強調する勝者のID。未確定時はnull
     */
    public record Card(MlbPostseasonSeries series, int column, int row, int rowSpan, Long winnerId) {
    }

    /**
     * 【ソースファイル名】
     * MlbPostseasonBracket.java
     *
     * 【概要】
     * 確定した勝ち上がりと、カード間の余白に描く線の座標を保持します。
     *
     * 【作成日】2026-12-04
     * 【最終更新日】2026-12-04
     *
     * @author masa
     * @version 1.0
     * @param source 接続元のカード
     * @param target 接続先のカード
     * @param column 接続線が通るCSSグリッドの列番号
     * @param points SVGの正規化された折れ線座標
     */
    public record Connection(Card source, Card target, int column, String points) {
    }
}
