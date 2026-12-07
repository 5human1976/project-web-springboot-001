# MLB DATA HUB 現行システム設計・API調査資料

調査日：2026-12-06（日本時間）
対象ベースライン：`main` / `0763f9977852b460b4079ac914db5508f4fcce88`
調査方法：ソース、テンプレート、静的資産、テスト用JSON、設定の読み取り。アプリのビルド・テスト・ブラウザー操作はこの資料作成時には実行していない。

## この資料の読み方

- 「現行実装」は調査時点のソースコードで確認した内容です。
- 「調査で確認」は実際に取得・閲覧できたAPI応答やテスト資産の内容です。
- 「候補」「未確認」は、現行実装やAPI契約として確認できていない内容です。
- APIは公開されているStatsAPIの応答を利用していますが、正式な公開仕様書、SLA、レート制限、将来互換性は確認できていません。
- ソースの参照箇所はリポジトリ相対パスと主なクラス・メソッドで示します。行番号は資料作成後の編集で変わる可能性があります。

## 1. システム全体概要

MLB DATA HUBは、Spring Boot MVC、Thymeleaf、Java 21で構成したサーバー描画型のMLB情報閲覧アプリケーションです。試合一覧、順位表、ポストシーズン、試合詳細、チーム詳細、選手詳細の6画面を提供します。URLのGETパラメータで検索条件と画面間の戻り先を引き継ぎます。

通常画面データは外部StatsAPIから都度取得します。DB、アプリ内キャッシュ、認証情報、定期更新ジョブは現在の構成で確認できません。データ保存を伴わず、ブラウザーのJavaScriptは画面操作とグラフ描画などに使われます。

```mermaid
flowchart LR
  B[ブラウザー] -->|GET| C[MlbController]
  C --> T[Thymeleafテンプレート]
  C --> S[各種Service]
  S --> H[共有JDK HttpClient]
  H --> A[MLB StatsAPI]
  T --> B
  B --> J[静的JavaScript / CSS]
```

画面ルートは `/mlb`、`/mlb/standings`、`/mlb/postseason`、`/mlb/game/{gamePk}`、`/mlb/team/{teamId}`、`/mlb/player/{playerId}` です。`/` のHelloControllerは別の簡易デモです。

**根拠:** `pom.xml`; `src/main/java/uechi/MlbController.java`; `src/main/java/uechi/MlbHttpClientConfig.java`; `src/main/resources/templates/`; `src/main/resources/static/`.

### 画像化用要約

- **ページタイトル:** MLB DATA HUB システム概要
- **サブタイトル:** Spring Boot MVCでMLBデータを表示する6画面
- **主要説明項目:** ブラウザーのGET要求をControllerが受け、ServiceがStatsAPIを読み、Thymeleafで画面を返す
- **補足ポイント:** 6画面 / サーバー描画 / 外部APIを都度取得 / DB・キャッシュなし
- **図解案:** ブラウザー→Controller→Service→共有HttpClient→StatsAPI、テンプレートからブラウザーへの戻り矢印
- **重要なクラス名・API名:** `MlbController`; 各Service; `MlbHttpClientConfig`; MLB StatsAPI
- **強調する数値・技術用語:** Java 21、Spring Boot 4.1.1、6画面
- **注意事項:** HelloControllerの `/` はMLB画面の一つに数えない。未実装機能を現行機能として描かない

## 2. システム構成・アーキテクチャ

| 区分 | 現行構成 |
|---|---|
| Java / ビルド | Java 21、Maven、WAR packaging |
| アプリ | Spring Boot parent 4.1.1、Spring MVC、Thymeleaf |
| HTTP | 共有JDK `HttpClient`。connect timeout 10秒、各API要求timeout 20秒 |
| JSON | Spring Boot管理下のJackson 3系 `tools.jackson...` API |
| フロント | Thymeleaf、CSS、バニラJavaScript。SPAではない |
| テスト | Spring MVC test starter、JUnit/Mockito等はBoot parent管理。モジュールで個別バージョン固定なし |
| 設定 | `application.properties` はアプリ名のみ。APIキー等の設定は確認できない |

Maven Wrapperはwrapper 3.3.4、配布先のMavenは3.9.16です。Mavenの有効設定やローカル環境による上書きは、この読み取り調査では検証していません。

| 画面 | GETルート | Controllerハンドラー | テンプレート | 主なデータ |
|---|---|---|---|---|
| 試合一覧 | `/mlb` | `mlb` | `mlb.html` | 対象日の試合 |
| 順位表 | `/mlb/standings` | `standings` | `mlb-standings.html` | AL/NL・6地区順位 |
| ポストシーズン | `/mlb/postseason` | `postseason` | `mlb-postseason.html` | シリーズ、試合、勝敗、トーナメント表 |
| 試合詳細 | `/mlb/game/{gamePk}` | `detail` | `mlb-detail.html` | スコア、ラインナップ、投手、打撃、決定投手 |
| チーム詳細 | `/mlb/team/{teamId}` | `team` | `mlb-team.html` | チームプロフィール、年度別ロスター |
| 選手詳細 | `/mlb/player/{playerId}` | `player` | `mlb-player.html` | プロフィール、年度別打撃・投球成績 |

共通テンプレートは `fragments/header.html`、`sidebar.html`、`game-status.html`。画面別CSSは `static/css/pages/` にあり、共通CSSは `layout.css`、`components.css`、球団色は `team-colors.css` です。JavaScriptは `layout.js`、`team-detail.js`、`player-detail.js` です。

**根拠:** `pom.xml`; `mvnw`; `src/main/resources/application.properties`; `src/main/java/uechi/MlbController.java`; `src/main/resources/templates/fragments/`; `src/main/resources/static/`.

### Controller・Service依存関係

```mermaid
flowchart TB
  C[MlbController]
  C --> G[MlbGameService]
  C --> S[MlbStandingsService]
  C --> P[MlbPostseasonService]
  C --> T[MlbTeamService]
  C --> U[MlbPlayerService]
  G --> H[共有HttpClient + JsonMapper]
  S --> H
  P --> H
  T --> H
  U --> H
  C --> B[MlbPostseasonBracketBuilder]
  C --> V[MlbPlayerStatsView]
```

`MlbController`は5つの取得Serviceをコンストラクタ注入します。`MlbPostseasonBracketBuilder`と`MlbPlayerStatsView`は取得済みモデルを画面用に加工する静的処理で、追加のHTTP通信を行いません。5 Serviceは`MlbHttpClientConfig`で作成される共有HttpClientとSpring管理のJsonMapperを受け取ります。

### Spring MVCリクエスト処理

```mermaid
sequenceDiagram
  actor User as 利用者
  participant Browser as ブラウザー
  participant Dispatcher as Spring MVC
  participant Controller as MlbController
  participant Service as Service
  participant API as MLB StatsAPI
  participant View as Thymeleaf
  User->>Browser: GET URL + query parameters
  Browser->>Dispatcher: HTTP GET
  Dispatcher->>Controller: path/queryを型変換してhandler呼出し
  Controller->>Controller: Model初期化・入力検証
  Controller->>Service: 有効な条件で取得要求
  Service->>API: HTTP GET
  API-->>Service: JSON / HTTP状態
  Service-->>Controller: Java modelまたはIllegalStateException
  Controller->>Controller: Modelへ結果または画面用エラー設定
  Controller-->>Dispatcher: view name
  Dispatcher->>View: Modelを渡してHTML描画
  View-->>Browser: HTML response
```

GETパラメータの型変換に失敗すると、Handler実行前にSpring MVCがエラーを扱います。順位表の`season`だけはControllerの`@ExceptionHandler`が対象を限定して入力エラー画面へ戻します。他の型変換失敗は再送出され、Springの既定処理になります。

### API失敗時の共通異常系

サービスはHTTP非200、IOException、JSON構造不正等を`IllegalStateException`へまとめます。割り込み時はinterrupt flagを復元します。Controllerは画面ごとにエラーメッセージを設定し、一覧/順位表/ポストシーズンは選択条件・フォームを維持します。詳細・チーム・選手は取得前に戻り先Modelを作るためAPI失敗でもナビゲーション情報を保持します。選手プロフィール、打撃、投球とチームプロフィール、ロスターは別々の取得・エラー表示です。一方のAPI失敗で取得済みの別データを消しません。

### 主要ファイル構成

```text
project-web-springboot-001/
├─ pom.xml, mvnw, mvnw.cmd, .mvn/wrapper/
├─ src/main/java/uechi/                 # 本番Java 30クラス
├─ src/main/resources/
│  ├─ application.properties
│  ├─ templates/                        # 6ページ + 3共通フラグメント
│  └─ static/                           # CSS, JavaScript, layout preview
└─ src/test/
   ├─ java/uechi/                       # テスト9クラス
   └─ resources/postseason/             # 2022〜2026固定JSON
```

### 本番Javaクラス一覧（30）

| クラス | 役割 |
|---|---|
| `HelloController` | ルート `/` の簡易デモ |
| `MlbController` | 6画面のルーティング、入力検証、Model、エラー処理 |
| `ProjectWebSpringboot001Application` | Spring Boot起動クラス |
| `ServletInitializer` | WAR/Servletコンテナ起動設定 |
| `MlbHttpClientConfig` | 共有JDK HttpClient構成 |
| `MlbJsonUtils` | JSONの任意文字列・整数読取補助 |
| `MlbGameService` | 日程と試合feedを取得・変換 |
| `MlbGame` | 試合一覧の画面モデル |
| `MlbGameDetail` | 試合詳細・スコア・チーム情報の画面モデル |
| `MlbInningScore` | イニング単位の得点 |
| `MlbBatter` | 試合別打者成績 |
| `MlbPitcher` | 試合別投手成績 |
| `MlbTeamPlayers` | チーム別先発/交代打者・投手のグループ |
| `MlbStandingsService` | レギュラーシーズン順位を取得・整列 |
| `MlbStandingDivision` | 地区とチーム順位の画面モデル |
| `MlbStandingTeam` | 球団順位行モデル |
| `MlbPostseasonService` | シリーズAPI解析・試合重複/勝敗検証 |
| `MlbPostseasonRules` | 対応年度と必要勝数の規則 |
| `MlbPostseasonGame` | シリーズ内試合モデル |
| `MlbPostseasonSeries` | シリーズ対戦・勝数・勝者状態 |
| `MlbPostseasonBracketBuilder` | シリーズからブラケット配置を構築 |
| `MlbPostseasonBracket` | ブラケット・接続線データrecord |
| `MlbTeamService` | チームプロフィールとロスター取得 |
| `MlbTeamProfile` | チーム基本情報モデル |
| `MlbTeamRosterPlayer` | ロスター選手行モデル |
| `MlbPlayerService` | 選手プロフィールと年度成績取得 |
| `MlbPlayerProfile` | 選手プロフィールモデル |
| `MlbPlayerHittingSeason` | 年度別打撃成績モデル |
| `MlbPlayerPitchingSeason` | 年度別投球成績モデル |
| `MlbPlayerStatsView` | 成績表/グラフ共通行、極値比較モデル |

### Serviceの主要public API

| Service | publicメソッド | 引数 | 戻り値 |
|---|---|---|---|
| `MlbGameService` | `getGames` | `LocalDate targetDate` | `List<MlbGame>` |
|  | `getGameDetail` | `long gamePk` | `MlbGameDetail` |
| `MlbStandingsService` | `getStandings` | `int season` | `List<MlbStandingDivision>` |
| `MlbPostseasonService` | `getPostseasonSeries` | `int season` | `List<MlbPostseasonSeries>` |
| `MlbTeamService` | `getTeamProfile` | `long teamId` | `MlbTeamProfile` |
|  | `getTeamRoster` | `long teamId, int season` | `List<MlbTeamRosterPlayer>` |
| `MlbPlayerService` | `getPlayerProfile` | `long playerId` | `MlbPlayerProfile` |
|  | `getPlayerHittingYearByYear` | `long playerId` | `List<MlbPlayerHittingSeason>` |
|  | `getPlayerPitchingYearByYear` | `long playerId` | `List<MlbPlayerPitchingSeason>` |

constructorは各Serviceで`HttpClient, JsonMapper`を受け取ります。`MlbPlayerStatsView.hitting(List<MlbPlayerHittingSeason>)`と`pitching(List<MlbPlayerPitchingSeason>)`は取得済み成績を`Stats`へ変換します。`MlbPostseasonRules.supportedSeasons()`, `supports(int)`, `requiredWins(int,String)`は規則参照用です。

### 現行API・HTTP通信

ソース内で確認できる**8個の一意なパス形式、9個の用途別要求**を下表に示します。選手年度成績は同一パスをhitting/pitchingの異なるクエリで使用するため、用途数が1つ多くなります。全てGETです。

| 用途 | パス・主要クエリ | 呼び出し元 | 主な応答利用 |
|---|---|---|---|
| 日程 | `/api/v1/schedule?sportId=1&date={date}` | `MlbGameService.getGames` | 試合日程。対象日と前日を照会 |
| 試合フィード | `/api/v1.1/game/{gamePk}/feed/live` | `MlbGameService.getGameDetail` | 試合情報、linescore、boxscore |
| 順位表 | `/api/v1/standings?leagueId=103,104&season={year}&standingsTypes=regularSeason` | `MlbStandingsService.getStandings` | AL/NL地区成績 |
| シリーズ日程 | `/api/v1/schedule/postseason/series?season={year}&sportId=1` | `MlbPostseasonService.getPostseasonSeries` | シリーズと試合、得点、状態、勝者フラグ |
| チームプロフィール | `/api/v1/teams/{teamId}` | `MlbTeamService.getTeamProfile` | 球団名、略称、リーグ、地区、球場 |
| ロスター | `/api/v1/teams/{teamId}/roster?rosterType=fullSeason&season={year}` | `MlbTeamService.getTeamRoster` | 年度別選手、背番号、ポジション |
| 選手プロフィール | `/api/v1/people/{playerId}?hydrate=currentTeam` | `MlbPlayerService.getPlayerProfile` | 個人属性、現所属球団 |
| 打撃年度成績 | `/api/v1/people/{playerId}/stats?stats=yearByYear&group=hitting` | `getPlayerHittingYearByYear` | 年度別打撃成績 |
| 投球年度成績 | `/api/v1/people/{playerId}/stats?stats=yearByYear&group=pitching` | `getPlayerPitchingYearByYear` | 年度別投球成績 |

StatsAPIはソースコード上で固定のホスト `statsapi.mlb.com` を使用し、共通HttpClientを共有します。接続10秒・要求20秒のタイムアウトを設定しています。成功扱いはHTTP 200で、応答文字列をUTF-8で読みます。リトライ、バックオフ、キャッシュ、認証、明示的なUser-Agent設定は確認できません。

障害時はサービスが `IllegalStateException` を投げ、Controllerは画面用エラーを設定します。詳細・選手・チームでは、API失敗時も戻り先Model属性を先に保持します。Playerのプロフィール、打撃、投球取得は個別エラー表示です。MLB側の利用制限・稼働率・契約上の権利は、本資料のソース調査からは確定できません。

**根拠:** `MlbHttpClientConfig.mlbHttpClient`; `MlbGameService`; `MlbStandingsService`; `MlbPostseasonService`; `MlbTeamService`; `MlbPlayerService`.

### 画像化用要約

- **ページタイトル:** 技術構成と6画面
- **サブタイトル:** Java 21・Spring Boot・Thymeleaf
- **主要説明項目:** 画面ごとにControllerとテンプレートを分け、共通部品と静的資産を共有する
- **補足ポイント:** Maven WAR / 6画面 / Controller→5 Service / 8 API paths・9用途 / 30 Java classes
- **図解案:** Controller・5 Service・共有HttpClientと6画面/APIの対応
- **重要なクラス名・API名:** `MlbController`; 各HTMLテンプレート; 共通フラグメント
- **強調する数値・技術用語:** Spring Boot 4.1.1、Java 21、6画面
- **注意事項:** JUnit等の依存バージョンは本モジュールで固定されず、Boot parentに委ねる

## 3. ファイル構成・クラス構成

主要ファイルツリー、30本番クラス、Service APIは第2章「主要ファイル構成」に列挙しています。データ取得とモデル変換の責務はService単位に分け、テンプレート用の型は用途ごとに小さいJavaクラス/recordへ分離しています。APIパス一覧・利用クラスは第2章のService APIおよび第4〜7章に対応します。

### 画像化用要約

- **ページタイトル:** ファイル構成とクラス責務
- **サブタイトル:** 30本番Javaクラスを役割別に整理
- **主要説明項目:** Controller、5 Service、JSON helper、画面モデル、ブラケット・stats view
- **図解案:** ControllerからService、Serviceからモデルへの依存図とファイルツリー
- **重要なクラス名・API名:** `MlbController`; `MlbGameService`; `MlbPostseasonService`; `MlbPlayerStatsView`
- **強調する数値・技術用語:** Javaクラス30、Service 5、画面6
- **注意事項:** この章は責務の要約。詳細のpublicメソッドは第2章表を参照

## 4. 画面構成・画面遷移設計

パラメータはURLで明示的に引き継がれます。`season` と `postseasonSeason` は別用途です。

| パラメータ | 用途 |
|---|---|
| `from` | 遷移元コンテキスト。`standings`、`postseason`をテンプレートが判定 |
| `postseasonSeason` | ポストシーズンからの戻り先年度。現行規則では2022–2026を許可 |
| `season` | 順位表年度、チームロスター年度、ポストシーズン画面の選択年度 |
| `gamePk` | 試合ID。詳細画面ではパス変数、他画面では戻り先用クエリ |
| `targetDate` | 試合一覧の対象日、試合詳細・選手・チーム経由の戻り情報 |
| `teamId` | `long` path (`/mlb/team/{teamId}`) または`Long` optional query。選手画面のチーム戻り先 |
| `playerId` | `long` required path (`/mlb/player/{playerId}`)。プロフィール・stats取得ID |

### 全パラメータの型・必須性・初期値・検証

| Route / parameter | Java型・必須 | 初期値 | 入力チェック/挙動 |
|---|---|---|---|
| `/mlb?targetDate` | `LocalDate`, optional | null。日付なしは検索のみ | ISO `yyyy-MM-dd`; 不正変換はSpring標準処理 |
| `/mlb/game/{gamePk}` | `long`, required path | なし | 整数変換。正数検証はService側のgamePk処理 |
| detail `from` | `String`, optional | null | `postseason`のみ戻り先条件に使用 |
| detail `postseasonSeason` | `String`, optional | null | parse後、規則登録年度（2022〜2026）だけ有効 |
| detail `targetDate` | `LocalDate`, optional | null | ISO日付 |
| `/mlb/player/{playerId}` | `long`, required path | なし | 整数変換。API応答ID照合 |
| player `teamId`, `gamePk` | `Long`, optional | null | 数値変換。戻り先優先順に利用 |
| player `season` | `Integer`, optional | null | 画面表示文脈保持。Roster取得には直接使用しない |
| player `from`, `postseasonSeason` | `String`, optional | null | `postseasonSeason`のみ登録年度検証 |
| player `targetDate` | `LocalDate`, optional | null | ISO日付 |
| `/mlb/team/{teamId}` | `long`, required path | なし | 数値変換 |
| team `season` | `String`, optional | `targetDate.year`, それ以外はJST現在年 | 整数かつ1876〜JST現在年。無効時ロスターをskipしエラー表示 |
| team `gamePk` | `Long`, optional | null | 数値変換 |
| team `from`, `postseasonSeason` | `String`, optional | null | postseason year is independently validated |
| team `targetDate` | `LocalDate`, optional | null | ISO日付 |
| `/mlb/standings?season` | `Integer`, optional | 2025 | 2000〜JST現在年。不正整数は専用例外handler |
| `/mlb/postseason?season` | `String`, optional | 2025 | 整数parse + 対応年度2022〜2026 |

Pathの`gamePk`,`teamId`,`playerId`は必須です。`from`は列挙型ではなく、完全一致の文字列として画面側で分岐します。不正なquery型変換への専用handlerは順位表seasonのみです。

遷移と戻り先の実装ルール:

1. 通常試合一覧は `targetDate` を試合詳細に渡し、試合詳細は日付があれば同日一覧へ戻します。
2. ポストシーズン一覧は `from=postseason` と `postseasonSeason` を試合詳細へ渡します。有効な年度ならポストシーズン一覧へ戻ります。
3. 試合詳細から選手・チームへは `from`、`postseasonSeason`、`gamePk`、`targetDate` を渡します。
4. 選手画面は `teamId` があればチームへ、なければ `gamePk` があれば試合へ戻します。
5. チーム画面は `from=standings` なら順位表へ、`gamePk` があれば試合へ戻します。
6. チームのロスター年度フォームは `season` のみ変更し、他の戻り先パラメータをhidden inputで保持します。

不正または未対応の `postseasonSeason` はポストシーズン戻り先として有効にならず、通常の既存リンクへフォールバックします。現在サポートされるポストシーズン年度は `MlbPostseasonRules` に列挙されています。2025だけに固定された検証ではありません。

```mermaid
flowchart LR
  G[試合一覧] -->|targetDate| D[試合詳細]
  S[順位表] -->|teamId, season, from=standings| T[チーム詳細]
  P[ポストシーズン] -->|from, postseasonSeason| D
  D -->|gamePk, targetDate, from, postseasonSeason| T
  D -->|同じ戻り情報| U[選手詳細]
  T -->|teamId, season, 戻り情報| U
  U -->|teamIdがあればチームを優先| T
  U -->|teamIdなし・gamePkあり| D
  D -->|有効なpostseasonSeason| P
  D -->|targetDateあり| G
  T -->|from=standingsを優先| S
```

### 戻り先の判定優先順位・直接アクセス

| 画面 | 優先順位 |
|---|---|
| 試合詳細 | `from=postseason`かつpostseasonSeasonが有効 → `/mlb/postseason?season=...`; それ以外はtargetDateあり → `/mlb?targetDate=...`; なし → `/mlb` |
| 選手詳細 | teamIdあり → チーム詳細; なければgamePkあり → 試合詳細（targetDate/from/postseasonSeason維持）; いずれもなし → 通常試合一覧 |
| チーム詳細 | `from=standings` → 順位表（season維持）; それ以外でgamePkあり → 試合詳細; なし → 通常試合一覧 |

直接URLで詳細へ入った場合、任意の戻り先パラメータはないものとして通常一覧へ戻るリンクを表示します。数値型のpath/queryが型変換できない場合はHandler前に拒否されます。未知の`from`は特別な戻り先を選びません。無効postseasonSeasonはpostseason復帰条件を満たしません。

### 画面遷移シーケンス

```mermaid
sequenceDiagram
  participant G as 試合一覧
  participant D as 試合詳細
  participant P as 選手詳細
  participant T as チーム詳細
  G->>D: gamePk + targetDate
  D->>P: playerId + gamePk + targetDate/from/postseasonSeason
  P->>D: gamePk + targetDate (teamIdなしの場合)
  D->>T: teamId + gamePk + targetDate/from/postseasonSeason
  T->>P: playerId + teamId + season + 戻り先値
  P->>T: teamIdありを優先
```

```mermaid
sequenceDiagram
  participant S as 順位表
  participant T as チーム詳細
  participant P as 選手詳細
  S->>T: teamId + season + from=standings
  T->>P: playerId + teamId + season + from
  P->>T: teamIdありを優先
  T->>S: from=standings時は順位表へ戻る
```

```mermaid
sequenceDiagram
  participant G as 試合一覧
  participant D as 試合詳細
  participant P as 選手詳細
  G->>D: gamePk + targetDate
  D->>P: playerId + gamePk + targetDate
  P->>D: gamePk + targetDate
  D->>G: targetDateで元の日付を再検索
```

```mermaid
sequenceDiagram
  participant P as ポストシーズン一覧
  participant D as 試合詳細
  participant T as チーム詳細
  participant U as 選手詳細
  P->>D: from=postseason + postseasonSeason
  D->>T: teamId + gamePk + postseasonSeason
  T->>U: playerId + teamId + roster season + postseasonSeason
  U->>T: teamIdありを優先
  T->>D: gamePk + postseasonSeason
  D->>P: 対応するseasonで戻る
```

**根拠:** `MlbController.detail/player/team/preparePostseasonNavigation`; `mlb.html`; `mlb-detail.html`; `mlb-team.html`; `mlb-player.html`; `mlb-postseason.html`.

### 画像化用要約

- **ページタイトル:** 画面遷移と戻り先
- **サブタイトル:** URLパラメータで元画面の文脈を保持
- **主要説明項目:** 画面を行き来しても試合日、試合、チーム、ポストシーズン年度を失わない
- **補足ポイント:** `from` / `postseasonSeason` / `season` / `gamePk` / `targetDate`
- **図解案:** 通常試合・ポストシーズンから詳細、チーム・選手を経由して戻る循環図
- **重要なクラス名・API名:** `MlbController`; 各画面テンプレート
- **強調する数値・技術用語:** 有効なポストシーズン年度は現状2022–2026
- **注意事項:** `season`（順位表・ロスター）と`postseasonSeason`を混同しない

## 5. 試合一覧・試合詳細設計

通常試合一覧では、`MlbGameService.getGames(targetDate)` が対象日と前日のscheduleを取得します。UTCの`gameDate`をAsia/Tokyoへ変換し、JSTの日付が指定日と一致する試合を残します。`gamePk`で重複を除きます。試合が0件なら空状態を表示します。日付未指定時は一覧サービスを呼びません。

`MlbGame`には `gamePk`、元の日時、JST表示日時、Away/Homeチーム名、状態、球場、シリーズ説明、シリーズ試合番号が入ります。試合詳細リンクは `/mlb/game/{gamePk}?targetDate=...` です。

詳細画面はlive feedから取得します。主要なJSON場所は `gameData.datetime`、`gameData.teams.away/home`、`gameData.status`、`gameData.venue`、`liveData.linescore`、`liveData.decisions`、`liveData.boxscore.teams.away/home` です。スコアのR/H/E・イニング・勝敗投手等を表示し、チーム別boxscoreから野手・投手を組み立てます。

野手はboxscoreの`batters`順と`battingOrder`から先発/交代選手を分け、打順枠・交代順で整列します。投手は`pitchers`配列の元順を使い、先頭を先発、末尾を最終登板（投手が1人の場合は先発のみ）、中間を救援とします。ID重複、無効な打順、名前欠損は対象選手を除外します。失われた選手を別投手へ繰り上げません。

整数スタッツの欠損は`null`として保持し、画面では `-` 表示です。得点0は有効な0として表示されます。打者本塁打は1以上、投手奪三振は10以上でハイライトします。これは表示規則であり、記録の判定ではありません。

**根拠:** `MlbGameService.getGames/getGameDetail/getTeamPlayers`; `MlbGame`; `MlbGameDetail`; `MlbBatter`; `MlbPitcher`; `mlb.html`; `mlb-detail.html`; `fragments/game-status.html`.

### 試合一覧・詳細・選手詳細の取得シーケンス

```mermaid
sequenceDiagram
  participant B as Browser
  participant C as MlbController
  participant G as MlbGameService
  participant A as StatsAPI
  B->>C: GET /mlb?targetDate=date
  C->>G: getGames(date)
  loop targetDate-1 and targetDate
    G->>A: GET schedule?sportId=1&date=...
    A-->>G: dates[].games[] JSON
  end
  G-->>C: List<MlbGame> (JST filter/dedupe)
  C-->>B: mlb.html
  B->>C: GET /mlb/game/{gamePk}
  C->>G: getGameDetail(gamePk)
  G->>A: GET /api/v1.1/game/{gamePk}/feed/live
  A-->>G: gameData + liveData JSON
  G-->>C: MlbGameDetail
  C-->>B: mlb-detail.html
  B->>C: GET /mlb/player/{playerId}
  C->>A: profile + hitting stats + pitching stats (3 independent GETs)
  A-->>C: people[] / stats[].splits[]
  C-->>B: mlb-player.html
```

**試合詳細からの異常系:** feed取得またはJSON解析失敗では`gameDetail`を使えず、エラー表示とgamePk/targetDate/from/postseasonSeasonを保って戻りリンクを描画します。**選手詳細の異常系:** profile、hitting、pitchingの3取得は独立し、各エラー領域を分けます。成功した他のセクションとナビゲーション値を保持します。

### Player詳細の成績項目・比較条件

| 領域 | 全項目（表示順） | 極値条件 | 値が有効となる条件 |
|---|---|---|---|
| 打撃 | G, AB, H, HR, RBI, BB, K, SB, AVG, OPS | 最大値。ただしKは最小値 | MLB sport=1、gameType=R、1年度につき単一行または一意の年度合計。AVG/OPSはAB>0 |
| 投球 | G, GS, W, L, SV, ERA, IP, H, ER, BB, SO, WHIP | 最大: G, GS, W, SV, IP, SO。最小: L, ERA, H, ER, BB, WHIP | MLB sport=1、gameType=R、1年度につき単一行または一意の年度合計。ERA/WHIPは投球アウト>0 |

少なくとも2つの比較可能な数値がある指標だけ極値を決めます。同率の全行をhighlightします。欠損・数値不正は比較対象外です。投球回は野球表記の`.0/.1/.2`をアウト数へ変換して比較し、表示文字列は維持します。除外年度は一意の年度合計を特定できない複数チーム年度です。

### 画像化用要約

- **ページタイトル:** 試合一覧からボックススコアへ
- **サブタイトル:** JST日付で対象試合を絞り、live feedで詳細化
- **主要説明項目:** UTC時刻をJSTに直し、詳細ではイニング・スコア・選手成績を表示する
- **補足ポイント:** 対象日＋前日取得 / JST日付フィルター / gamePk重複排除 / 野手・投手分類
- **図解案:** Schedule→日付変換・抽出→詳細Feed→R/H/Eと選手別boxscore
- **重要なクラス名・API名:** `MlbGameService`; `/schedule`; `/game/{gamePk}/feed/live`
- **強調する数値・技術用語:** 本塁打1+、投手奪三振10+を視覚強調
- **注意事項:** 欠損値`null`と数値0を区別。投手順を詰め替えない

## 6. 順位表・ポストシーズン設計

### 順位表

`MlbStandingsService`はリーグID 103/104、regularSeason、seasonを指定して取得します。地区IDの表示順はAL East 201、AL Central 202、AL West 200、NL East 204、NL Central 205、NL West 203です。順位、勝敗、勝率、ゲーム差を表示します。チームリンクは `teamId`、`season`、`from=standings` を保持します。Controllerの選択可能年度は2000年から日本時間の現在年までです。

### ポストシーズン

`MlbPostseasonService`は既存のseries schedule APIを使います。画面はAL、NL、WSの順にリーグ/シリーズを表示し、試合表にはJST日時、Away/Home、得点、状態、試合詳細リンクを含みます。対応年度は `MlbPostseasonRules` で2022–2026に明示されています。画面既定値は2025年です。

シリーズ集計はゲーム終了4項目（abstractState `Final`、detailedState `Final`、codedGameState `F`、statusCode `F`）を確認し、gamePk重複、年度・gameType・参加チーム・試合順・gamesInSeriesを検証します。勝者フラグはJSON booleanとして保持し、両チームtrue、欠損、スコア矛盾、ID不正などを不確実として扱います。正常な試合の確認済み勝数は維持しつつ、不明試合が決着に影響し得る場合は勝者を確定しません。2022–2026の勝数規則はF=2、D=3、L=4、W=4勝です。

トーナメント表は `MlbPostseasonBracketBuilder` が計算済みシリーズから生成します。シリーズ一覧も維持し、ブラケットへ置けないものは一覧側に残ります。これは別API通信をしません。

**根拠:** `MlbStandingsService`; `MlbPostseasonRules`; `MlbPostseasonService`; `MlbPostseasonSeries`; `MlbPostseasonGame`; `MlbPostseasonBracketBuilder`; `mlb-standings.html`; `mlb-postseason.html`.

### 画像化用要約

- **ページタイトル:** 順位表とポストシーズン
- **サブタイトル:** リーグ・地区順位とシリーズ勝敗を表示
- **主要説明項目:** 年度・リーグを保ち、確認可能なシリーズ結果だけで勝者を確定する
- **補足ポイント:** AL/NL 6地区 / 2022–2026ルール / 11シリーズ・47試合は2025 fixture値 / 不確実なら未確定
- **図解案:** 6地区順位カードとWC→DS→CS→WSのブラケット
- **重要なクラス名・API名:** `MlbStandingsService`; `MlbPostseasonService`; postseason series API
- **強調する数値・技術用語:** F=2勝、D=3勝、L/W=4勝
- **注意事項:** fixtureの件数は固定JSONからの値であり、この資料作成時のlive応答件数ではない

## 7. チーム詳細・選手詳細設計

### チーム

`MlbTeamService`はプロフィールと年度ロスターを別要求で取得します。プロフィールは `/teams/{teamId}`、ロスターは `rosterType=fullSeason` と `season` を指定します。Controllerの初期年度は戻り日付があればその年、なければ日本時間の現在年です。ロスター年度は1876年から現在年の範囲を検証します。ポストシーズン年度とは独立しています。

チーム詳細の選手リンクは `teamId`、ロスター`season`、`from`、`postseasonSeason`、`gamePk`、`targetDate` を保持します。年度変更フォームもhidden inputで戻り先を維持します。チーム名等のローカル識別に30球団の静的カラー定義を使います。

### 選手

プロフィールは `people/{playerId}?hydrate=currentTeam` から取得し、現所属球団を含む基本情報を表示します。身長・体重の単位変換、年齢計算はサーバー側で行います。年度別打撃・投球成績は同じpeople stats endpointを `group=hitting` または `group=pitching` で呼びます。

成績の比較対象はMLB（sport.id=1）のレギュラーシーズン（gameType R）です。複数球団所属年は年度合計を優先します。合計行を確定できない年度は比較・グラフから除外します。各指標の極値セルを同率も含めて強調します。打率/OPS等の率指標は比較に必要な機会数が正のとき有効です。投球回は野球表記をアウト数へ解釈して比較します。

ブラウザーの`player-detail.js`はHTMLに埋め込まれたデータからグラフを描画し、指標選択で切り替えます。`team-detail.js`はロスターの文字検索とポジション絞り込みです。JavaScriptから外部APIを呼び出す実装は確認できません。

**根拠:** `MlbTeamService`; `MlbPlayerService`; `MlbPlayerStatsView`; `MlbTeamProfile`; `MlbTeamRosterPlayer`; `MlbPlayerProfile`; `mlb-team.html`; `mlb-player.html`; `team-detail.js`; `player-detail.js`; `team-colors.css`.

### 画像化用要約

- **ページタイトル:** チーム・選手の年度データ
- **サブタイトル:** 現在の球団情報と過年度成績を別々に扱う
- **主要説明項目:** 年度ロスター、現所属、年度合計を区別してリンクと比較を維持する
- **補足ポイント:** チームprofile + roster / player profile + hitting + pitching / MLBレギュラーシーズン比較
- **図解案:** Team→Roster→Player、Player→ProfileとHitting/Pitching statsのデータ構成
- **重要なクラス名・API名:** `MlbTeamService`; `MlbPlayerService`; people/team StatsAPI
- **強調する数値・技術用語:** 30球団の静的カラー / `group=hitting|pitching`
- **注意事項:** `season`はロスター/成績年度、`postseasonSeason`は戻り先年度

## 8. 共通UI・レスポンシブ設計

全画面が共通ヘッダー、サイドバー、メイン領域を使います。共通UIはカード、ボタン、入力、表、エラー/空状態、状態バッジをCSSクラスとして定義します。表は横スクロール領域、フォーカス可能なregion、ラベルを付けます。球団色は静的CSS変数・クラスで適用します。

基本レイアウトはCSS Grid/Flexbox、画面内部はCSS container queryを利用します。全体のモバイル切替は768pxです。狭い画面では文字・余白・カードを縮小し、サイドバーとニュースパネルを開閉します。JavaScriptが初期化できないと操作ボタンが表示されないプログレッシブエンハンスメントを採用しています。Escapeでパネルを閉じてフォーカスを戻す等の操作があります。テーブルのオーバーフロー案内はResizeObserverとresizeで更新します。

画面別container queryの例は、順位表800/1200px、試合詳細580/1200px、チーム・選手プロフィール500/900px、選手年度表1600pxです。これらの幅はコンテナの幅であり、端末画面のブレークポイントとは別です。

実機iPhone Safari等での操作は、本資料作成時点では未確認です。CSS/HTMLの存在だけでは、全端末での視認性・タッチ操作・アクセシビリティ適合を証明しません。

**根拠:** `static/css/layout.css`; `components.css`; `team-colors.css`; `static/css/pages/*.css`; `static/js/layout.js`; 各画面テンプレート.

### 画像化用要約

- **ページタイトル:** 共通UIとレスポンシブ
- **サブタイトル:** 共通部品、球団色、画面幅に応じた配置
- **主要説明項目:** 共通基盤を使いながら表・カードを表示幅に合わせる
- **補足ポイント:** 768pxモバイル切替 / container query / 表の横スクロール / キーボード操作
- **図解案:** DesktopとMobileの共通シェル、狭幅でのナビ開閉と表スクロール
- **重要なクラス名・API名:** `layout.css`; `components.css`; `layout.js`; `app-table-scroll`
- **強調する数値・技術用語:** 768 / 800 / 1200 / 1600px（用途の異なる閾値）
- **注意事項:** 実機ブラウザーで未確認の項目は「検証済み」としない

## 9. テスト設計・品質管理

プロジェクトには30個の本番Javaクラス、9個のテストクラスがあります。既存テストはサービス解析、画面遷移、成績表示、ブラケット等を扱います。ポストシーズンテストには `mlb.live=true` のsystem propertyで有効化される実APIテストがあります。`src/test/resources/postseason/2022.json`〜`2026.json`は固定fixtureです。

### テストクラス一覧（9）

| テストクラス | 主な検証 |
|---|---|
| `ProjectWebSpringboot001ApplicationTests` | Spring構成での共有HttpClientと接続timeout |
| `MlbJsonUtilsTests` | 空/欠損/型不正/境界値のJSON変換 |
| `MlbNavigationTests` | 6画面のThymeleaf描画、リンク・パラメータ保持、空/失敗状態、レスポンシブ共通UI |
| `MlbPlayerServiceTests` | Profile/splits解析、ID検証、年齢・単位変換、独立失敗 |
| `MlbPlayerStatsViewTests` | 年度行選択、比較・率条件、同率極値、投球回変換 |
| `MlbPostseasonBracketBuilderTests` | ラウンド配置、team IDによる接続、曖昧/未確定勝者拒否 |
| `MlbPostseasonServiceTests` | API解析、HTTP/割り込み、勝敗集計、重複/延期/不確実、2022–2026 fixture/live |
| `MlbStandingsServiceTests` | 順位JSON解析・整列・欠損、要求条件、Controller年度検証 |
| `MlbTeamServiceTests` | Team profile/roster解析と独立失敗 |

### 第11-5報告済みテスト・成果物実績

次の数値は過去の第11-5作業報告からの転記です。**今回、新たにビルド・テストまたはWAR生成を実施して再検証した結果ではありません。**

| 項目 | 過去報告値 |
|---|---:|
| 通常テスト | 265件 |
| 成功 / 失敗 / エラー / スキップ | 264 / 0 / 0 / 1 |
| 実API有効時 `MlbPostseasonServiceTests` | 95件成功 |
| 対象年度 / シリーズ | 2022〜2026 / 55シリーズ |
| WAR生成・起動確認 | 成功と報告 |
| WARサイズ | 21,616,858 bytes |
| 第11章 | 条件付き完了との報告 |

現資料作成時に行ったのは、基準コミットの照合、ソース・テスト・固定fixtureの読み取り、資料の構成/UTF-8/Markdown差分検査のみです。上記報告値を現行環境で再実行した結果として引用してはいけません。

### 残課題・確認候補

以下は設計・追加検証候補で、現行実装済みの機能として扱いません。

- iPhone等の実機Safariでの目視・タッチ操作。入力高さ、focus表示、sticky列の影も含む。
- 長い選手キャリアのグラフ可読性と、全年度で複数の同率極値がある場合の凡例・視覚確認。
- 球団色のコントラスト、色覚差への補助、画面/ブラウザー別の表示確認。
- API要求・失敗のサーバー側ログ、運用監視、レート制限・再試行方針の調査。
- 実API・ブラウザー検証成果物の保存・バックアップ手順。
- 実データの変化に対するfixture更新方針と、非公式APIの互換性確認。
- HTMLのリンク生成テストは存在するが、実ブラウザーでの全経路一括確認は別途必要。
- 試合詳細の「本塁打0・奪三振0」境界値を独立組合せで網羅するテストの有無は、既存テストの厳密なケース単位で再点検する余地がある。現在のテンプレートでは0はハイライトしない。

### 調査での基準状態

- ベースライン: `0763f9977852b460b4079ac914db5508f4fcce88` (`main`)
- 調査開始時の作業ツリー: clean
- この作業: この資料2点以外のアプリコードは編集しない
- この補足作業時: Maven build/test、アプリ起動、ブラウザー手動操作は未実施。第11-5の数値は過去報告値
- 2025 fixture: 11シリーズ・47試合は固定fixtureから確認。今回live APIを読んで件数を再確認した意味ではない

### 調査参考URL

- MLB StatsAPIの実応答（試合813024）: [Live Feed JSON](https://statsapi.mlb.com/api/v1.1/game/813024/feed/live) — 2026-12-06閲覧。公式なデータ応答例であり仕様保証ではない。
- API一覧のコミュニティ資料: [MLB-StatsAPI Endpoints Wiki](https://github.com/toddrob99/MLB-StatsAPI/wiki/Endpoints) — 非公式、無保証と明記された第三者資料。
- feed概要のコミュニティ資料: [SportsDataverse MLB API Reference](https://py.sportsdataverse.org/docs/mlb/reference/mlb_api/other) — 第三者の解説。
- MLBデータ利用上の著作権表示: [MLB GDX Copyright](https://gdx.mlb.com/components/copyright.txt) — 2026-12-06閲覧。個人・非商用・非一括利用等の記載を含む。再配布・商用利用・画像取得の権利は別途確認が必要。

### 画像化用要約

- **ページタイトル:** 実装状況と次の確認
- **サブタイトル:** ソース確認済みの範囲と未検証領域を区別
- **主要説明項目:** 現行設計の根拠と、実機・運用で確認が必要な項目を分ける
- **補足ポイント:** 30本番クラス / 9テストクラス / fixture 11シリーズ47試合 / 実機未確認
- **図解案:** 「確認済み」「ソース上実装」「未検証」「将来候補」の4段階ボード
- **重要なクラス名・API名:** `MlbNavigationTests`; `MlbPostseasonServiceTests`; 固定JSON fixture
- **強調する数値・技術用語:** ベースライン`0763f997`; 2025 fixture 11/47
- **注意事項:** Maven・起動・ブラウザー操作をこの資料作成で実行していない。API仕様・利用条件は変わり得る
