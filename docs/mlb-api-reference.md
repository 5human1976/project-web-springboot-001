# MLB DATA HUB APIリファレンス・拡張調査資料

調査日：2026-12-06（日本時間）
対象ベースライン：`main` / `0763f9977852b460b4079ac914db5508f4fcce88`
対象範囲：現行ソースのStatsAPI要求、参照するJSON構造、候補機能22項目。API契約の正式な仕様書としては扱わない。

## この資料の読み方・現行通信の共通仕様

アプリが直接アクセスするホストは `https://statsapi.mlb.com` です。以下のパス・クエリはソースに記載された現在の要求形式です。実際の応答フィールドは試合・年度・API更新により欠損や型差があり得ます。

`MlbHttpClientConfig`は共有JDK HttpClientを構成し、接続timeoutは10秒です。サービス要求timeoutは20秒、GET、HTTP 200を成功扱い、UTF-8でJSONを読みます。認証、リトライ、キャッシュ、ポーリング、APIレート制御は確認できません。

現行ソースの8パス形式/9用途を章2に記します。外部API候補のうち現行サービスにない項目は候補として明示し、利用可否を断定しません。

## 1. MLB Stats API 基本仕様・利用方法

| # | 用途 | パス形式 | クエリの要点 | 現行画面 |
|---|---|---|---|---|
| 1 | 日程 | `/api/v1/schedule` | `sportId=1`, `date` | 試合一覧 |
| 2 | 詳細feed | `/api/v1.1/game/{gamePk}/feed/live` | gamePk path | 試合詳細 |
| 3 | 順位表 | `/api/v1/standings` | `leagueId=103,104`, `season`, `standingsTypes=regularSeason` | 順位表 |
| 4 | POシリーズ日程 | `/api/v1/schedule/postseason/series` | `season`, `sportId=1` | ポストシーズン |
| 5 | チームプロフィール | `/api/v1/teams/{teamId}` | なし | チーム詳細 |
| 6 | 年度別ロスター | `/api/v1/teams/{teamId}/roster` | `rosterType=fullSeason`, `season` | チーム詳細 |
| 7 | 選手プロフィール | `/api/v1/people/{playerId}` | `hydrate=currentTeam` | 選手詳細 |
| 8 | 選手年度stats | `/api/v1/people/{playerId}/stats` | `stats=yearByYear`, `group=hitting` または `pitching` | 選手詳細 |

この一覧は8種類のパス形式、9用途（statsのhitting/pitchingを分ける）です。全てGETです。ポストシーズンテストがfixtureに加えて行うlive要求は同じseries endpointを使います。

```mermaid
flowchart TB
  subgraph Current[現行実装 9用途]
    S[Schedule]
    F[Live Feed]
    ST[Standings]
    PS[Postseason Series]
    TP[Team Profile]
    TR[Team Roster]
    PP[Player Profile]
    PH[Hitting Stats]
    PT[Pitching Stats]
  end
  S --> G[試合一覧]
  F --> GD[試合詳細]
  ST --> SD[順位表]
  PS --> PD[ポストシーズン]
  TP --> TD[チーム詳細]
  TR --> TD
  PP --> PL[選手詳細]
  PH --> PL
  PT --> PL
```

**根拠:** `MlbGameService`; `MlbStandingsService`; `MlbPostseasonService`; `MlbTeamService`; `MlbPlayerService`; `MlbHttpClientConfig`.

### 画像化用要約

- **ページタイトル:** 現行StatsAPI一覧
- **サブタイトル:** 8パス形式を9つの用途で使用
- **主要説明項目:** 現行画面のデータ取得先を、実装されている範囲に絞って把握する
- **補足ポイント:** Schedule / Feed / Standings / Series / Team / Roster / People / Stats
- **図解案:** 9用途のAPIから6画面へ矢印を引く
- **重要なクラス名・API名:** 5サービス、共有 `HttpClient`
- **強調する数値・技術用語:** 8 unique paths、9 call patterns、GETのみ
- **注意事項:** 正式仕様、認証条件、rate limitはソースから確定しない

## 2. 現在使用中のAPI一覧

### 9用途のリクエスト詳細

以下はソースから組み立てを確認したURL形式です。`{...}`は実行時の値です。JavaのJSONフィールド型は読み取り処理に応じた型として記し、API側スキーマ保証とは区別します。

| # | 正確なURL形式・method | path / query parameters | 主なJSON path・型 | Java変換・利用画面 |
|---:|---|---|---|---|
| 1 | `GET https://statsapi.mlb.com/api/v1/schedule?sportId=1&date={yyyy-MM-dd}` | pathなし; `sportId`:整数; `date`:日付文字列。対象日と前日を要求 | `dates[].games[]` / `gamePk`: number, `gameDate`: string, `teams.*.team.name`: string, `status.detailedState`: string, `venue.name`: string, `seriesGameNumber`: number | `MlbGameService.getGames(LocalDate)` → `List<MlbGame>`。JST変換・対象日抽出・ID重複除外。試合一覧 |
| 2 | `GET https://statsapi.mlb.com/api/v1.1/game/{gamePk}/feed/live` | path `gamePk`:試合ID整数 | `gameData.datetime.dateTime`: string; `gameData.teams.*.id/name`; `liveData.linescore.teams.*.runs/hits/errors`: number; `liveData.linescore.innings[]`; `liveData.boxscore.teams.*`; `liveData.decisions.*.fullName` | `MlbGameService.getGameDetail(long)` → `MlbGameDetail`。明細、inning、`MlbBatter`/`MlbPitcher`。試合詳細 |
| 3 | `GET https://statsapi.mlb.com/api/v1/standings?leagueId=103,104&season={year}&standingsTypes=regularSeason` | `leagueId`:CSV整数; `season`:整数; standingsTypes文字列 | `records[]`; league/division `id`: number; `teamRecords[].team.id/name`; `divisionRank/wins/losses`: number; `winningPercentage/gamesBack`: string | `MlbStandingsService.getStandings(int)` → `List<MlbStandingDivision>`、`MlbStandingTeam`。順位表 |
| 4 | `GET https://statsapi.mlb.com/api/v1/schedule/postseason/series?season={year}&sportId=1` | `season`:整数; `sportId`:整数 | `series[].series.id`: string; `series.gameType`: string; `games[]`; `gamePk`: number; status fields: string; `teams.away/home.team.id/name`: number/string; score:number; `isWinner`: boolean; `gamesInSeries/seriesGameNumber`: number | `MlbPostseasonService.getPostseasonSeries(int)` → `List<MlbPostseasonSeries>` containing `MlbPostseasonGame`。シリーズ一覧・ブラケット |
| 5 | `GET https://statsapi.mlb.com/api/v1/teams/{teamId}` | path `teamId`:整数 | `teams[].id`: number; `name/abbreviation`: string; `league/division.name`; `venue.name` | `MlbTeamService.getTeamProfile(long)` → `MlbTeamProfile`。チーム詳細 |
| 6 | `GET https://statsapi.mlb.com/api/v1/teams/{teamId}/roster?rosterType=fullSeason&season={year}` | path `teamId`; `rosterType`; `season`:整数 | `roster[].person.id`: number; `fullName`, `jerseyNumber`, `position.name`: string | `MlbTeamService.getTeamRoster(long,int)` → `List<MlbTeamRosterPlayer>`。チーム詳細 |
| 7 | `GET https://statsapi.mlb.com/api/v1/people/{playerId}?hydrate=currentTeam` | path `playerId`; hydrate文字列 | `people[].id`: number; `fullName`: string; `primaryPosition.name`; `currentTeam.id/name`; height/weight/date strings/numbers | `MlbPlayerService.getPlayerProfile(long)` → `MlbPlayerProfile`。選手詳細 |
| 8 | `GET https://statsapi.mlb.com/api/v1/people/{playerId}/stats?stats=yearByYear&group=hitting` | path `playerId`; `stats`, `group`文字列 | `stats[].splits[]`; `season`: string; `stat` object with integral values and rate strings; `team.id/name`; `sport.id`, `gameType`, `numTeams` | `MlbPlayerService.getPlayerHittingYearByYear(long)` → `List<MlbPlayerHittingSeason>`; `MlbPlayerStatsView.hitting` → `Stats`. 選手詳細 |
| 9 | `GET https://statsapi.mlb.com/api/v1/people/{playerId}/stats?stats=yearByYear&group=pitching` | path `playerId`; `stats`, `group`文字列 | `stats[].splits[]`; `gamesPlayed/gamesStarted/wins/losses/saves`, `hits/earnedRuns/baseOnBalls/strikeOuts`: integral; `era/inningsPitched/whip`: string | `MlbPlayerService.getPlayerPitchingYearByYear(long)` → `List<MlbPlayerPitchingSeason>`; `MlbPlayerStatsView.pitching` → `Stats`. 選手詳細 |

### 共通仕様と注意

- 全要求はGET。アプリはHTTP 200以外、IOException、JSON/Jackson例外を失敗とし、サービス例外をControllerが画面エラーへ変換します。
- HttpClient connect timeout 10秒、各要求timeout 20秒。リトライ、Cache-Control、認証、API keyは現行ソースで確認できません。
- 数値の欠損/不正型は必須構造でない限り`null`等として表示対象から外します。ゼロは欠損と同一視しません。
- scheduleでUTC日時をAsia/Tokyoに変換します。PlayerのMLBレギュラーシーズン比較は `sport.id==1 && gameType==R` で絞り込みます。
- 2025ポストシーズンの11シリーズ/47試合は保存fixtureにある値。現在のAPI一覧表は実通信コードの記述を示します。
- JSON pathはアプリが参照する箇所であり、MLBが保証する正式スキーマ定義ではありません。

**根拠:** 各ServiceのURI組立、`JsonNode`型チェック、model constructor呼出し。ソース位置は設計資料第2章のクラス一覧に記載。

### 画像化用要約

- **ページタイトル:** 現在使用中のAPI一覧
- **サブタイトル:** 8パス形式・9用途を画面モデルに接続
- **主要説明項目:** HTTP GET、全URL、JSON path、Java型とモデル、利用画面
- **図解案:** API 9用途からService・画面モデル・6画面への対応図
- **重要なクラス名・API名:** 5 Service; `MlbHttpClientConfig`; StatsAPI
- **強調する数値・技術用語:** 8 unique path / 9 request patterns / 10s connect / 20s request
- **注意事項:** JSON pathは実装の参照点で、正式な公開schema保証ではない

## 3. 試合・順位・ポストシーズンAPI

第2章のAPI 1〜4を主に扱います。

### JSONモデル対応

| API | 入力チェック/変換 | model/表示 |
|---|---|---|
| schedule | `dates`/`games`配列、positive `gamePk`、parse可能`gameDate`。前日と対象日を取得後JST対象日で絞る | `MlbGame`: gamePk/date/JST/teams/status/venue/series |
| live feed | root gamePkとgameData/liveData構造を読む。boxscore選手ID・名前・打順を個別検証 | `MlbGameDetail`, `MlbInningScore`, `MlbTeamPlayers`, `MlbBatter`, `MlbPitcher` |
| standings | records/league/division/teamRecordsを解析。地区ID固定順、divisionRank順 | `MlbStandingDivision`, `MlbStandingTeam`; 6地区画面 |
| postseason series | status 4項目でFinal確認。Boolean winner flags、得点、チームID、gamePk重複、シリーズ必要勝数を相互検証 | `MlbPostseasonGame`, `MlbPostseasonSeries`; 確認済み勝数と未確定状態を分離 |

### Live Feedの実応答調査

2026-12-06に[試合813024のLive Feed JSON](https://statsapi.mlb.com/api/v1.1/game/813024/feed/live)を閲覧しました。JSON応答、`gamePk`、gameDataのFinal状態、liveData領域を確認しました。1件の試合Feedを閲覧したことはリアルタイム遅延、ポーリング推奨、ID安定性、SLAの検証ではありません。

応答内で確認対象となる代表的な階層は `liveData.plays.allPlays[]`、その `playEvents[]`、`details`、`pitchData`、`hitData`、`result` です。イベントによってpitch/hit dataが欠けることがあります。event配列が訂正・追記された場合の再同期はアプリ未実装です。現在は詳細画面表示時にfeedを一回取得します。

### StatsAPI Live Feedの調査と将来のリアルタイム機能

### 実際に確認したこと

2026-12-06に `https://statsapi.mlb.com/api/v1.1/game/813024/feed/live` を閲覧しました。応答は`gamePk=813024`を含むJSONで、`gameData`に2025年の試合情報とFinal状態、`liveData`にライブデータ領域がありました。これによりfeed endpointと一試合の応答例は確認しました。現在のアプリがライブ更新を行うこと、応答間隔、試合中の更新遅延、SLAを意味しません。

アプリは各画面要求時にfeedを1回取得し、定期再取得・WebSocket/SSE・ブラウザーからのAPI直呼出しをしていません。`metaData.wait`等の値が応答にあっても、ソースはそれをポーリング間隔として使っていません。

将来リアルタイム表示を行う前に、少なくとも次を別途調査します。

1. 試合中に同じfeedを時刻を変えて取得し、pitch/play等の変更箇所と更新遅延を比較する。
2. 安定したイベントID（例: play識別子、打席index等）が対象データに存在するか確認し、値の不変性を検証する。
3. 試合進行状態・中断・訂正・再開時に過去イベントが更新または撤回される挙動を確認する。
4. 取得頻度、同時接続数、負荷、利用規約をMLBの適用条件に照らして決める。
5. mph等の単位・null・計測値の有無をフィールド単位で確認してから変換する。
6. サーバー側のポーリングとキャッシュ、ブラウザーへの配信方式、切断時の再同期を設計する。

速度換算式の候補は mph × 1.609344 = km/h ですが、値と単位の提供が対象イベントで確認された場合のみ適用します。実況コメントや解説文の生成は別のアプリ機能で、StatsAPIの構造だけから生成済みテキスト提供があるとは判断しません。

**根拠:** `MlbGameService.getGameDetail`; live feed実応答; `layout.js`等に外部API通信なし。

### 画像化用要約

- **ページタイトル:** 試合・順位・ポストシーズンAPI
- **サブタイトル:** JSONから画面モデルへ変換する4つの取得経路
- **主要説明項目:** ScheduleのJST処理、Live Feed boxscore、地区順位、シリーズ勝数検証
- **図解案:** API応答ツリー→モデル→試合/順位/ブラケット画面
- **重要なクラス名・API名:** `MlbGameService`; `MlbStandingsService`; `MlbPostseasonService`; `/schedule`; `/feed/live`
- **強調する数値・技術用語:** 4 status fields / Boolean `isWinner` / gamePk重複除外
- **注意事項:** Live Feed一応答の目視はリアルタイム動作やAPI契約の証明ではない

## 4. チーム・選手・成績API

第2章のAPI 5〜9を主に扱います。

| データ | JSON path例 | 型/変換の注意 |
|---|---|---|
| 球団一覧候補 | `teams[].id`, `name`, `abbreviation`, `league`, `division`, `venue`, `active` | IDはnumber、名称類はstring、activeはboolean。現行チーム詳細は単一team endpointだけ |
| 球団profile | `teams[0]` | 返却team IDを識別子としてJava `long`; profile文字列は欠損許容 |
| roster | `roster[].person.id`, `fullName`, `jerseyNumber`, `position.name` | player ID欠損の場合リンクなし。背番号は文字列として扱う |
| player profile | `people[0]` | 要求playerIdと応答IDを照合。身体寸法/生年月日欠損を許容 |
| hitting splits | `stats[].splits[].stat` | integer counts、率は文字列。season total rowをチーム別行と混同しない |
| pitching splits | 同上 | `inningsPitched`は野球表記文字列、outsへ変換して比較 |

選手画面の打撃項目は `G, AB, H, HR, RBI, BB, K, SB, AVG, OPS`。全項目最大値比較、Kだけ最小値比較です。AVG/OPSはAB>0が必要です。投球項目は `G, GS, W, L, SV, ERA, IP, H, ER, BB, SO, WHIP`。最小値はL/ERA/H/ER/BB/WHIP、その他は最大値。ERA/WHIPは投球アウトが正数である必要があります。MLBレギュラーシーズンの行だけを比較し、年度ごとに唯一行または一意の年度合計を選びます。2値未満の項目は極値表示なし。同率極値はすべてハイライトします。

### 画像化用要約

- **ページタイトル:** チーム・選手・成績API
- **サブタイトル:** プロフィール、ロスター、年度statsのモデル変換
- **主要説明項目:** ID/文字列/Boolean型、season total、G/AB/OPS、ERA/IP/WHIP比較条件
- **図解案:** Teams→Roster→People、People→Hitting/Pitching splitと表示グラフ
- **重要なクラス名・API名:** `MlbTeamService`; `MlbPlayerService`; `/teams`; `/people/{id}/stats`
- **強調する数値・技術用語:** hitting 10項目 / pitching 12項目 / 2比較値以上
- **注意事項:** 公開APIの型の全契約ではなく、現行応答の読み取り側型と画面条件

## 5. 将来利用するAPI・機能拡張

以下は第三者の公開資料からパス案・クエリ例が報告された候補と、実APIで応答確認した候補を分けて示します。StatsAPIは正式な一般公開スキーマ/SLAを確認できていないため、実応答が取得できないものを確定仕様にしません。

### 追加の公開API・実API調査

2026-12-06に実APIを開き、`GET https://statsapi.mlb.com/api/v1/teams?sportId=1`のJSONと`teams[]`各項目（id, name, abbreviation, league, division, venue, sport, active等）を確認しました。閲覧応答ではseasonが2026と記録されていました。このURLが無認証で取得できた時点の例であり、稼働保証ではありません。

| 優先候補 | 公開資料/URL案 | 候補パラメータ | 取得したい情報・JSON形状 | 実API確認 |
|---|---|---|---|---|
| MLB球団一覧 | `GET /api/v1/teams?sportId=1` | `sportId`; optional `season`, `teamIds`, `leagueIds`, `hydrate` (公開資料記載は要再確認) | `teams[]`: `id/name/abbreviation/teamName/locationName`, league/division/venue/sport objects, active | 実応答を2026-12-06に確認（team fields） |
| 選手一覧 | `GET /api/v1/sports/1/players?season={year}` または `GET /api/v1/teams/{teamId}/roster?rosterType=...&season=...` | season, team, rosterType | `roster[]`/players collectionとperson ID/name/position | sports players URLは外部ツールで取得不能。rosterは現行実装で確認済みだが全MLB一括一覧用途は未確認 |
| 野手ランキング | `GET /api/v1/stats/leaders?leaderCategories=homeRuns&season={year}&sportIds=1&statGroup=hitting&limit=...` | leaderCategories、season、sportIds、statGroup、limit、leagueIds等 | `leagueLeaders[]`やleaders/leader/person/stat構造（公開資料に基づく候補） | Public-MLB-API third-party docsで形式を確認、実APIは取得不能 |
| 投手ランキング | 同 `/stats/leaders` | `leaderCategories=earnedRunAverage|strikeouts|wins|saves`, `statGroup=pitching`, `season`, `sportIds`, `limit` | leader順位、person ID/name、stat value | 公開third-party docsの候補のみ。実API未確認 |
| 選手通算成績 | `GET /api/v1/people/{personId}/stats?stats=career&group=hitting`（またはpitching/fielding） | stats type、group、sportIds、leagueListId候補 | `stats[].splits[]`と`stat` object | `career` typeの具体値・形は非公式資料/コード例。実応答未確認 |
| 選手比較 | 現行people statsの複数person queryまたは複数要求 | personIds/personId、stats/group/season等 | IDごとのsplitsを揃えるアプリ処理 | StatsAPI一括比較APIとして確認していない。アプリ側機能候補 |
| チーム成績 | `GET /api/v1/teams/{teamId}/stats?season={year}&group=hitting,pitching,fielding&stats=season` | season, group, stats, sportIds候補 | `stats[].splits[].stat` | Public endpoint referencesに候補。実応答未確認 |
| 守備成績 | `/people/{id}/stats?...&group=fielding` または teams stats group fielding | season, group, stats type, position候補 | putouts/assists/errors/fielding percentage等を想定 | フィールド名/位置別splitを実応答で未確認 |
| 走塁成績 | `group=hitting` splits、またはStatcast search | season, group、leader category stolenBases候補 | stolenBases等。advanced running metricsの所在は要確認 | stats/leaders例以外は実API未確認 |
| 球場情報 | `GET /api/v1/venues?venueIds={id}` または `/venues/{id}` | venueIds, hydrate候補 | `venues[]`: id/name/location/capacityなどの候補 | 直接API取得不能。非公式endpointリストでパス候補 |
| 監督・コーチ | `GET /api/v1/teams/{teamId}/coaches?season={year}` | teamId, season, date/range候補 | coaches/person ID/name/title/season候補 | endpoint pathはthird-party endpoint listに記載。実API未確認 |
| チーム別日程 | 現行 `/api/v1/schedule?teamId={id}&season={year}` | teamId, seasonまたはdate/range, sportId | `dates[].games[]` | 現行scheduleはdateのみ要求。teamId/season条件の動作は未確認 |
| マスター情報 | `/api/v1/sports`, `/leagues`, `/divisions`, `/positions`, `/statGroups`, `/statTypes`候補 | ids/sportId等 | マスターごとの配列・ID/表示名 | `/sports`は閲覧例を以前確認。個々の一覧と網羅性は未確認 |
| 1球ごとの投球 | `/api/v1.1/game/{gamePk}/feed/live` | gamePk | `liveData.plays.allPlays[].playEvents[]`, `isPitch`, `pitchNumber`, `details`, `count`, `pitchData` | FeedのplayEvents階層を実応答例で確認。ただし全項目・イベント網羅性は未検証 |
| 球速・球種・結果 | feed `playEvents[].pitchData.startSpeed/endSpeed`, `details.type`, `details.description`, `result`候補 | gamePk | speed数値、球種code/description、count、pitch result | gamePk=813024の応答全フィールドで存在・単位を網羅検証していない |
| 球団ロゴ | MLB static URL convention候補、または第三者media provider | team fileCode/team ID | SVG/PNG/metadata | StatsAPIの正式logo endpointを確認できず。非公式画像ホストの利用権も要確認 |
| 選手写真 | MLB media/profile endpoint候補、第三者media provider | personId、サイズ | portrait URL/image asset | 現行people response/公開資料から正式画像仕様を確認できず |
| ユニフォーム情報 | `GET /api/v1/uniforms?teamId={id}` の候補 | teamId, season, gameType等 | uniform ID/画像/説明候補 | 非公式Gistにuniforms path例あり。実応答も公式説明も未確認 |

### 実APIと公開資料の確認区分

候補確認に使用した公開資料: [StatsAPI endpoint wiki (unofficial)](https://github.com/toddrob99/MLB-StatsAPI/wiki/Endpoints)、[Public-MLB-API stats docs (community-maintained)](https://github.com/pseudo-r/Public-MLB-API/blob/main/docs/stats.md)、[teams docs](https://github.com/pseudo-r/Public-MLB-API/blob/main/docs/teams.md)、[people docs](https://github.com/pseudo-r/Public-MLB-API/blob/main/docs/people.md)、[schedule docs](https://github.com/pseudo-r/Public-MLB-API/blob/main/docs/schedule.md)、[game feed docs](https://github.com/pseudo-r/Public-MLB-API/blob/main/docs/game.md)。これらはMLB公式仕様ではありません。

- **実API応答で確認:** `/api/v1/teams?sportId=1`の応答構造、`/api/v1.1/game/813024/feed/live`の試合feedとliveData階層。閲覧日2026-12-06。
- **現行ソースで確認:** 8パス形式・9用途のAPI一覧（第2章）。これは実装確認であり、今回それぞれのendpointをネットから再取得した意味ではありません。
- **第三者公開資料のみ:** stats/leaders、team coaches、career type、teams/stats等の候補URL/パラメータ。非公式docsは変更・誤記の可能性があります。
- **アクセス不能/未確認:** 選手一括一覧、stats leaders、venues、coaches、uniforms等を直接開く試みはWeb参照手段で取得できませんでした。ブロックの理由はこのツールのアクセス不能であり、APIが存在しないという証拠ではありません。
- **公式仕様未確認:** MLS Stats APIの包括的な開発者仕様、レート制限、SLA、画像使用・再配布条件。

### アプリ独自機能と外部APIの区別

お気に入り、メモ、ユーザー作成ランキング、個人設定はMLBデータ取得APIではありません。永続化するには認証、DB schema、CRUD、プライバシー/削除方針などのアプリ側設計が必要です。現在このプロジェクトにDB接続や保存機能は確認できず、`pom.xml`にもDB driver/data starterはありません。外部StatsAPIの機能として扱わず、将来のアプリ独自機能として要件定義します。

### 既存の22項目拡張候補

次は今後の要望に対する調査候補です。**すべて現行アプリ未実装**であり、URLの実在、仕様、利用権、必要パラメータが公開資料から保証されたものではありません。候補にはStatsAPIらしいパスを含めていますが、導入前に実応答と権利・制限を確認してください。

| # | 将来候補 | API候補/データ候補 | 現行との関係・確認事項 |
|---:|---|---|---|
| 1 | 最新ニュース | MLB公式News/記事API候補 | 現在のニュースパネルはレイアウト用内容。正式endpoint/配信権を要調査 |
| 2 | 試合前後の詳細 | schedule、feed/live | 現行schedule/feedを拡張。試合状態別のデータ差を検証 |
| 3 | リアルタイム速報 | feed/live、play-by-play | 現行は画面要求時の一度取得。ポーリング、訂正、イベント識別が必要 |
| 4 | 選手の通算成績 | people stats | 現行はyearByYear。career/aggregate stats query候補の応答確認が必要 |
| 5 | 投手の球種別分析 | feed/live pitch data、stats API候補 | 球種・分類・サンプル数・時代差を調査 |
| 6 | 打球データ | feed/live、Statcast/Savant候補 | exit velocity、launch angle等の供給元と権利を確認 |
| 7 | 球団・選手画像 | MLB画像/メディア配信候補 | 現行プロフィールに画像表示なし。URLと利用許諾を別確認 |
| 8 | 監督情報 | teams/people/roster候補 | 現行team profileモデル外。年度・役割の応答確認 |
| 9 | 球場情報 | teams、venues候補 | 現行は球場名のみ。住所、座席数、屋根等を確認 |
| 10 | シーズン日程 | schedule | 現行は日付単位。期間指定・延期・中止の完全性を確認 |
| 11 | 球団・選手検索 | teams/people search候補 | 現行はID指定のみ。query semantics・ページングを確認 |
| 12 | 選手プロフィール拡張 | people | 現行属性を拡張可能。個人情報・欠損・更新頻度を確認 |
| 13 | チーム詳細強化 | teams、roster、standings | 現行プロフィールとロスター。球団記録等は別API調査 |
| 14 | 試合詳細強化 | feed/live | 現行boxscore中心。詳細feedの項目・更新を追加調査 |
| 15 | 通算記録・受賞 | people stats、awards候補 | 受賞endpoint/record semanticsを確認 |
| 16 | 歴史データ | schedule, standings, stats | 取得可能期間・仕様変更・費用/制約を確認 |
| 17 | 選手ニュース | News API候補 | player IDとの紐付けと配信条件が必要 |
| 18 | 選手の出場履歴 | game logs/schedule/stats候補 | 年度statsから試合単位へ細分化。ページングを確認 |
| 19 | 選手比較 | people stats | 同一条件・年度・ポジション基準をアプリ側で定義 |
| 20 | 成績ランキング | stats/leaderboard候補 | 対象年度、規定打席/投球回、資格条件を検証 |
| 21 | トップ選手 | stats/leaderboard候補 | 項目別ランキングと同率順位の仕様が必要 |
| 22 | 個人用お気に入り | 原則アプリ独自保存 | MLB StatsAPIではなく認証/DB等の製品機能が必要 |

### 採用前の確認チェック

- 正式なMLB API仕様、利用規約、データ・画像の利用範囲、商用/再配布可否
- endpointとクエリ、返却型、ページング、空応答、削除・訂正動作
- レート制限、応答遅延、稼働率、認証、推奨取得頻度
- fixtureの保存/更新、PII、ログ上の識別子、キャッシュ期限
- 新規利用が既存画面遷移・`season`/`postseasonSeason`契約へ影響するか

**根拠:** 現行APIはソースコード。候補項目は将来案であり、個々のendpoint仕様を確認したものではありません。第三者endpoint一覧は参考に留めます。

### 画像化用要約

- **ページタイトル:** 外部API拡張候補22項目
- **サブタイトル:** 現行機能と将来候補を明確に区別
- **主要説明項目:** 22案を実装済みと誤認せず、仕様・権利・制約を調べてから選ぶ
- **補足ポイント:** ニュース / リアルタイム / 成績 / 画像 / 検索 / 比較 / ランキング / 個人機能
- **図解案:** 候補を「MLBデータ」「メディア」「アプリ独自機能」の3グループに分類
- **重要なクラス名・API名:** StatsAPI候補、Stats/Savant候補、独自DB候補
- **強調する数値・技術用語:** 22項目すべて未実装
- **注意事項:** 候補URLは正式仕様の保証ではない。画像・データ利用条件を確認する

### ソース・調査根拠、制約、残課題

### 主なソース参照

| 対象 | 主な参照先 |
|---|---|
| ルーティング、パラメータ、API失敗 | `src/main/java/uechi/MlbController.java` (`mlb`, `detail`, `player`, `team`, `standings`, `postseason`, `preparePostseasonNavigation`) |
| HTTP共通設定 | `src/main/java/uechi/MlbHttpClientConfig.java` (`mlbHttpClient`) |
| 通常試合 | `src/main/java/uechi/MlbGameService.java` (`getGames`, `getGameDetail`, `getTeamPlayers`) |
| 順位表 | `src/main/java/uechi/MlbStandingsService.java` (`getStandings`) |
| ポストシーズン | `MlbPostseasonService.java`, `MlbPostseasonRules.java`, `MlbPostseasonSeries.java`, `MlbPostseasonGame.java`, `MlbPostseasonBracketBuilder.java` |
| チーム | `MlbTeamService.java`; `MlbTeamProfile.java`; `MlbTeamRosterPlayer.java` |
| 選手 | `MlbPlayerService.java`; `MlbPlayerStatsView.java`; `MlbPlayerProfile.java`; hitting/pitching season models |
| 画面リンク | `src/main/resources/templates/mlb*.html` |
| レスポンシブUI | `src/main/resources/static/css/`; `src/main/resources/static/js/` |
| テスト | `src/test/java/uechi/` (9クラス); `src/test/resources/postseason/2022.json`〜`2026.json` |

### 公開資料と権利上の注意

2026-12-06に試合813024のlive feed応答を閲覧し、試合ID、gameData、Final状態、liveData領域の例を確認しました。StatsAPI応答に著作権表示が含まれ、MLB GDX copyright noticeは利用範囲を記載しています。権利判断はこの技術資料だけではできません。

参考資料:

- [MLB StatsAPI Live Feed: gamePk 813024](https://statsapi.mlb.com/api/v1.1/game/813024/feed/live) — 実応答例、閲覧日2026-12-06。
- [MLB GDX Copyright notice](https://gdx.mlb.com/components/copyright.txt) — 公式応答から参照される著作権条件。
- [MLB-StatsAPI Endpoints Wiki](https://github.com/toddrob99/MLB-StatsAPI/wiki/Endpoints) — 第三者の非公式endpoint一覧、無保証。
- [SportsDataverse MLB API Reference](https://py.sportsdataverse.org/docs/mlb/reference/mlb_api/other) — 第三者によるfeed等の解説。

公式の包括的API仕様書、SLA、レート制限をこの調査では確認できませんでした。公開URLへ到達できることは、正式サポート、永久互換性、商用・再配布権を意味しません。

### 調査実施状況

- 対象コミットは `0763f9977852b460b4079ac914db5508f4fcce88`。調査開始時に作業ツリーcleanを確認。
- ソース、テンプレート、設定、テストコード、固定fixtureを読み取り。
- 実API応答を閲覧できたものは `/api/v1/teams?sportId=1` と gamePk 813024のLive Feed。stats/leaders、venues、coaches、uniforms、player listへの直接アクセスは参照ツールで取得不能で、第三者資料または候補URLとして記載。現行の他endpointはソースコードと固定fixtureが根拠。
- Maven compile/test、Spring Boot起動、実ブラウザー遷移はこの文書作成で実施していない。
- 本文は調査資料であり、API契約書・利用許諾・動作保証ではない。
