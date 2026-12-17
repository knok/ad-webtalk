<!-- /autoplan restore point: "/home/knok/dev/ad-webtalk/.gstack/tmp/autoplan/master-autoplan-restore-20261217-112230.md" -->
# Webtalk 実装計画: URL 直接入力 ＋ 再生中の URL 表示

## URGENT, outside this plan

None.（security / data-loss findings は本 plan 外部で検出されず — gstack-artifact urgent: findings.jsonl 無し）

## Implementation plan

## 概要

Webtalk は現状、URL の入口が**他アプリからの共有**（`ACTION_SEND` / `ACTION_VIEW`）のみで、
アプリ単体では「読むページがない」状態だった。本計画で以下を追加する。

1. **MainActivity に URL 入力欄**（常時表示）を置き、「読む」ボタンで `ReadabilityService` を直接起動して読み上げる
2. **再生中も読み上げ元の URL を表示**する（`PlayerState.retryUrl` → `sourceUrl` への改名と、入力欄への反映）

## 課題

- URL の入口が共有 intent に限られ、アプリを単体で開いても手入力の手段がない
- `LoginWebViewActivity` の URL 入力欄は `webView.loadUrl()` するだけで**読み上げに繋がらない**（ADR-0003 で「ログイン専用」に役割を限定済み）
- 再生中の画面に「どの URL を読んでいるか」が表示されない（`retryUrl` は失敗時の再試行用に存在するが、再生中にも値は入っているのに未表示）

## 決定（grilling Q1〜Q16・すべて確定）

| # | 論点 | 決定 |
|---|------|------|
| Q1 | 入力欄の置き場所 | **MainActivity**（`LoginWebViewActivity` は「ログイン専用」に役割を限定） |
| Q2 | service 起動経路 | **`ReadabilityService.EXTRA_URL` を直接叩く**（ShareActivity 経由にしない。ShareActivity は外部共有の受け口として残す） |
| Q3 | URL 検証 | **同じ `UrlValidator.validate()`**（T2 で固まっていて JVM unit test 11件。裸ドメイン補完は YAGNI） |
| Q4/Q16 | GLOSSARY | 「読み上げセッション」の「**共有された**」→「**指定された**」に 1語修正 |
| Q5 | 入力欄の表示 | **常時表示** |
| Q6 | 既存 `R.id.login` | **そのまま残す**（ADR-0003 の先行ログイン→再試行フローを維持） |
| Q7 | ADR | **書かない**（hard-to-reverse / surprising / real trade-off を1つも満たさない） |
| Q8 | `retryUrl` の改名 | **`sourceUrl`** に改名（「読み上げ元の URL」は再試行不只で再生中にも存在する。PlayerController.kt / ReadabilityService.kt / MainActivity.kt の3ファイル・**9箇所**（コメント含む）） |
| Q9 | 入力欄への currentUrl 反映 | **`setText(currentUrl)`** ＋ **`hasFocus()` ガード**（ユーザー入力中の上書きを防ぐ） |
| Q10 | 「読む」押下の入力欄 | **入力欄のまま残す**（クリアしない） |
| Q11 | URL の表示形式 | **フル URL 表示**（EditText は横スクロール。host-only 表示はログ方針の領域） |
| Q12 | 入力欄の配置 | **`headline` の上（最上部）** |
| Q13 | service 起動 | **`startForegroundService(EXTRA_URL)`**（ShareActivity / `retry()` と同じ経路。Activity が visible なので Android 12+ で可） |
| Q14 | 通知許可 | **`ShareActivity` と同じフローを `MainActivity` にも追加**（未許可でも通知なしで再生は継続＝ T8 `NotificationDenied`） |
| Q15 | `IDLE_HINT` 文言 | **「他アプリから URL を共有すると」→ 手入力も案内する文言に更新** |

## 実装内容

### 1. `app/src/main/res/layout/activity_main.xml`

- `headline` の上に **URL 入力欄（EditText・`inputType=textUri`）＋「読む」ボタン** を追加
- 入力欄は常時表示（Q5）・横スクロール前提のフル URL 表示（Q11）

### 2. `app/src/main/java/dev/knok/webtalk/MainActivity.kt`

- 「読む」押下（IME「Go」アクションも同ハンドラ・Q17）:
  1. `UrlValidator.validate(input)`（Q3）
  2. 失敗時は **`stateView` にエラーメッセージ**（ShareActivity のフル画面差し替えは再生画面に合わないため。service 状態は変わらないので、次の状態変化まで表示が残る。厳格モード＝サイレント丢弃なし）
  3. 成功時 `NotificationPermission.shouldRequest(context)` → 未許可なら `requestPermissions`（Q14）→ `startForegroundService(Intent(ReadabilityService).putExtra(EXTRA_URL, url))`（Q13）
- `render()` で `setText(currentUrl)` ＋ **`hasFocus()` ガード**（Q9）: service からの state 更新で入力欄に読み上げ元 URL を反映するが、ユーザーが編集中なら上書きしない
- **null/空スキップガード**: `sourceUrl` が null/空の render（onStart の再 bind 即时同期含む）では `setText` 自身を省略 — ユーザー入力中の URL を消さない（`hasFocus()` ガードはフォーカス外取り逃がし）
- 「読む」押下後も入力欄はそのまま（Q10）
- class KDoc・`IDLE_HINT` の更新（Q15）

### 3. `app/src/main/java/dev/knok/webtalk/PlayerController.kt`

- `PlayerState.retryUrl` → **`sourceUrl`** に改名（KDoc 含む・**9箇所**: ReadabilityService 2 / PlayerController 3 / MainActivity 4）

### 4. `app/src/main/java/dev/knok/webtalk/ReadabilityService.kt`

- `retryUrl = lastUrl` → `sourceUrl = lastUrl`

### 5. `GLOSSARY.md`

- 「読み上げセッション」の定義「**共有された**1本のURL」→「**指定された**1本のURL」（Q4/Q16）

## 実装しないこと（deferred）

- 読み上げ履歴・セッション一覧（既存 TODOS）
- クリップボード検出による自動読み上げ（却下済み）
- 裸ドメイン（`example.com`）の補完（YAGNI）
- `LoginWebViewActivity` の URL 入力の読み上げ連携（役割はログイン専用のまま）
- 共有 URL の host-only 表示（Q11: フル URL）

## テスト方針

- **JVM unit**: `UrlValidator` は既存 11件がそのまま効く（新規経路でも同じ検証関数）
- **connected**: 既存 `ReadabilityServiceBindTest` 等が回帰を担保
- **実機 E2E**:
  1. MainActivity に URL 入力 →「読む」→ 読み上げ開始
  2. 再生中に入力欄に URL が表示される
  3. 入力欄にフォーカスして編集中は上書きされない（hasFocus ガード）＋ **再 bind 後（画面OFF→ON 等）に入力中の URL が消えない（null/空スキップガード）**
  4. 不正 URL（空・http 以外）で `stateView` にエラーメッセージ
  5. 通知許可未許可どちらでも再生継続
  6. IME「Go」で「読む」と同義（Q17）

## 影響範囲

- 変更ファイル: `activity_main.xml` / `MainActivity.kt` / `PlayerController.kt` / `ReadabilityService.kt` / `GLOSSARY.md`（5ファイル）
- `PlayerState` のコンストラクタ引数名変更（`retryUrl` → `sourceUrl`）— 呼び出しは service 内 `currentState()` と MainActivity の render のみ
- 公開 API 追加なし・manifest 変更なし・依存追加なし

## PR 分割

単一 PR（5ファイル・改名と UI 追加が一体）。レビュー可能な規模。

<!-- autoplan-accepted:ceo -->
- **T1 改名**: `PlayerState.retryUrl` → `sourceUrl`（9箇所: ReadabilityService 2 / PlayerController 3 / MainActivity 4・KDoc 含む）。検証: assembleDebug + `grep -rn retryUrl app/src/main` = 0件
- **T2 layout**: `headline` の上に URL 入力欄（EditText・inputType=textUri・imeOptions=actionGo）＋「読む」ボタン（常時表示・Q5/Q11/Q12）
- **T3 playUrl()**: validate（Q3）→ 不正時 `stateView` にエラーメッセージ（D16・service 状態不変）→ `NotificationPermission.shouldRequest` 未許可なら `requestPermissions`（Q14・拒否でも開始）→ `startForegroundService(EXTRA_URL)`（Q13）
- **T4 render 反映**: `setText(sourceUrl)` ＋ `hasFocus()` ガード（Q9）＋ **null/空スキップ**（D17・再bind 即时同期での入力 wipe 防止）
- **T5 文言**: IDLE_HINT が手入力も案内（Q15）＋ class KDoc 更新
- **T6 GLOSSARY**: 「共有された」→「指定された」（Q4/Q16）
- **T7 IME「Go」**: actionGo + OnEditorActionListener で「読む」と同義（Q17/D20）
- **T8 手動 E2E 6項目**: ①入力→読む→開始 ②再生中 URL 表示 ③focus ガード＋再bind 後入力保持 ④不正 URL で stateView エラー ⑤許可/拒否どちらでも再生継続 ⑥IME Go
- **TODOS 追記**: 既存「読み上げセッション履歴」項目の Context に「URL 直接入力には入力欄履歴の要求も含む」1 行（D21 defer・**反映済み**）
<!-- /autoplan-accepted:ceo -->

<!-- autoplan-accepted:eng -->
- **scope accepted as-is**（B skipped: 5ファイル < 8・新 class 0 < 2・新 decision 0）
- **shared-code 抽取 reject**（D19 確認）: 許可フロー helper 抽出は net ~5 行で abstraction 割に合わない → 2 caller 目（3箇所目）で再検討
- **activity レベル test GAP は D22（手動 E2E 6項目）でカバー**: espresso/activity test 基盤は追加しない（YAGNI）
- **Test Plan Artifact**: `~/.gstack/projects/ad-webtalk/knok-master-eng-review-test-plan-20261217-113900.md`（value card 7 枚・E2E①〜⑥ + 回帰 3 項目）
- **Regression rule 充足**: 改名 retryUrl→sourceUrl のテスト側参照 0件（grep 2026-12-17）→ ReadabilityServiceBindTest 等は無変更で回帰担保
- **T1〜T8 実行順（単一 lane）**: T1 改名 → T2 layout → T3 playUrl → T4 render → T5 文言 → T6 GLOSSARY → T7 IME Go → T8 実機 E2E
<!-- /autoplan-accepted:eng -->
## Review record

## Decision Audit Trail

<!-- AUTONOMOUS DECISION LOG -->
| # | Phase | Decision | Classification | Principle | Rationale | Rejected |
|---|-------|----------|----------------|-----------|-----------|----------|
| 1 | CEO 0E | review mode = SELECTIVE EXPANSION | mechanical | autoplan override | ceo-phase.md が mode を指定（added capability・5ファイル） | EXPANSION（platonic ideal 過剰）/ HOLD（cherry-pick 機会の损失） |
| 2 | CEO 0G #1 | IME「Go」アクション ACCEPTED（Q17） | taste | P2 boil lakes | 入力欄ありで Enter 無反応は不自然・既存ハンドラ 1 行呼出・S | skip（UX 穴を残す） |
| 3 | CEO 0G #2 | URL 入力履歴 DEFERRED | taste | P3 | 既存 TODOS「読み上げセッション履歴」に包含・新規 TODO 不要 | 今 PR に同梱（M・scope 超過） |
| 4 | CEO 0G #3 | クリップボード事前入力 SKIPPED | mechanical | 既存決定 | v1 CEO plan「クリップボード検出 → 却下（プライバシー）」 | 追加（却下決定の覆し・名称付き harm 無し） |
| 5 | CEO 0G #4 | 空入力で「読む」disabled 化 SKIPPED | mechanical | P5 explicit | 厳格モード（サイレント丢弃なし・v1 決定）と整合 → エラー表示に統一 | disabled 化（2 経路の挙動が割れる） |
| 6 | CEO 0G #5 | クリア（×）ボタン SKIPPED | mechanical | P3 | YAGNI・テキスト選択＋削除で covered | 追加 |
| 7 | CEO 0H F1 | 不正 URL エラー = `stateView` メッセージ | mechanical | P5 | ShareActivity フル画面差し替えは再生画面に合わない・service 状態不変で次状態変化まで残る | フル画面差し替え（再生 UI 消失） |
| 8 | CEO 0H F2 | render null/空スキップガード追加 | mechanical | P1 completeness | 再bind 即时同期（sourceUrl=null）で入力 wipe・hasFocus はフォーカス外取り逃がし | なし（実害バグ shipped） |
| 9 | CEO 0H F3 | 改名箇所数 7〜8 → **9箇所** | mechanical | measured | grep 2026-12-17: ReadabilityService 2 / PlayerController 3 / MainActivity 4 | 7〜8（過小計上） |
| 10 | CEO 0H F4 / Eng §2 | 許可フロー重複 = keep（helper 抽出 reject） | taste | P3 fewer moving parts | 2 call site・net ~5 行・3箇所目で再検討（rule of three） | 抽出（新 seam + 移行成本 >  Savings） |
| 11 | CEO §6 / Eng §3 | activity レベル test = 手動 E2E 6項目（espresso 基盤追加しない） | taste | P3 | 1 feature・5ファイルに test 基盤は過大・既存 connected は無変更で回帰担保 | espresso/activity test 基盤（infra 追加） |
| 12 | Eng §1 | red flag #6（許可フロー二重）= D19 引用で close | mechanical | 既存承認 | CEO F4 と同一決定の再確認 | 再調査 |

User Challenges: **0**（premise 全て妥当・逆風なし）。

### Phase skips（autoplan driver）

- **Phase 2 (Design): skipped — no UI scope detected**（Phase 0 scope tool: `uiRequired=false` / uiMatches=0）。補償: TODOS「UI 目視チェック（Eミュレ）」既存方針（実装後 uiautomator dump＋PNG ピクセル解析）
- **Phase 2.5 (DX): skipped — no developer-facing scope detected**（`dxRequired=false` / matchCount=1 閾値未達）

<!-- autoplan-baseline-edits:ceo {"sourceSha256":"673e7dfe4412f7f9a7f7892c51affe372c7a28c27070f2807fe37458422af725","replacements":[{"oldText":"- 「読む」押下:\n  1. `UrlValidator.validate(input)`（Q3）\n  2. 失敗時は画面にエラー状態（ShareActivity と同じ `InvalidUrlReason` の扱い）\n  3. 成功時 `NotificationPermission.shouldRequest(context)` → 未許可なら `requestPermissions`（Q14）→ `startForegroundService(Intent(ReadabilityService).putExtra(EXTRA_URL, url))`（Q13）\n- `render()` で `setText(currentUrl)` ＋ **`hasFocus()` ガード**（Q9）: service からの state 更新で入力欄に読み上げ元 URL を反映するが、ユーザーが編集中なら上書きしない\n- 「読む」押下後も入力欄はそのまま（Q10）\n- class KDoc・`IDLE_HINT` の更新（Q15）","newText":"- 「読む」押下（IME「Go」アクションも同ハンドラ・Q17）:\n  1. `UrlValidator.validate(input)`（Q3）\n  2. 失敗時は **`stateView` にエラーメッセージ**（ShareActivity のフル画面差し替えは再生画面に合わないため。service 状態は変わらないので、次の状態変化まで表示が残る。厳格モード＝サイレント丢弃なし）\n  3. 成功時 `NotificationPermission.shouldRequest(context)` → 未許可なら `requestPermissions`（Q14）→ `startForegroundService(Intent(ReadabilityService).putExtra(EXTRA_URL, url))`（Q13）\n- `render()` で `setText(currentUrl)` ＋ **`hasFocus()` ガード**（Q9）: service からの state 更新で入力欄に読み上げ元 URL を反映するが、ユーザーが編集中なら上書きしない\n- **null/空スキップガード**: `sourceUrl` が null/空の render（onStart の再 bind 即时同期含む）では `setText` 自身を省略 — ユーザー入力中の URL を消さない（`hasFocus()` ガードはフォーカス外取り逃がし）\n- 「読む」押下後も入力欄はそのまま（Q10）\n- class KDoc・`IDLE_HINT` の更新（Q15）"}]} -->

### Mode handoff（0E）

`Auto-decided review mode → SELECTIVE EXPANSION (your preference).` — autoplan override（ceo-phase.md: Mode selection SELECTIVE EXPANSION）。5ファイルの追加capability plan で、HOLD の 3チェック＋10x ambition＋delight scan（cherry-pick ceremony）を回す。Platonic ideal は EXPANSION 専用のため非実行。QUESTION_TUNING=false・AskUserQuestion 無し（pi host）→ autoplan auto-decide。

0D: **No new approach decision was needed**（Q1〜Q16 は grilling で確定済み・回答参照付き）。

### 0A Premise Challenge

- **Premise 1「アプリ単体から URL を入れたい」**: 有効。共有 intent が唯一の入口で、アプリを単体で開くと「読むページがない」。do-nothing cost = アプリが共有の属設備品になる。Q1 で LoginWebViewActivity 案も却下済み（ログイン専用への役割限定）
- **Premise 2「retryUrl は sourceUrl に改名すべき」**: 有効。`currentState()` は無条件で `retryUrl = lastUrl` を流しており（ReadabilityService.kt:386）、再生中にも値は入っている。表示するのに名前が再試行专用なのは不誠実。改名スコープ 9箇所 [measured: grep]
- **Premise 3「再生中も URL を表示」**: ユーザー明示要望。Q9〜Q11 で方式確定（同コンポーネント・hasFocus ガード・フル URL）
- **User Challenges**: なし（premise 全て妥当・逆風なし）

### 0B Existing Code Leverage（REALITY rows）

- `UrlValidator.validate()` — そのまま再利用（Q3）。JVM unit test 11件がそのまま効く
- `ReadabilityService.EXTRA_URL` 経路 — app/src/main/java/dev/knok/webtalk/ShareActivity.kt:65-70 / MainActivity#retry() と同一経路を再利用（Q2/Q13）
- `NotificationPermission.shouldRequest/REQUEST_CODE` — app/src/main/java/dev/knok/webtalk/ShareActivity.kt:37-45 のフローを複製（Q14）
- `render()`/`PlayerStateListener` — 拡張（sourceUrl 反映）。新 stateful object なし
- `retry()`/`openLoginWithRetryUrl()` — 改名参照のみ（MainActivity.kt:146-161）

```
REALITY: premise-table pass — retryUrl 全状態 flow: app/src/main/java/dev/knok/webtalk/ReadabilityService.kt:386 / lastUrl null 初期化: app/src/main/java/dev/knok/webtalk/ReadabilityService.kt:84 / ShareActivity startForegroundService: app/src/main/java/dev/knok/webtalk/ShareActivity.kt:65-70 / MainActivity 許可処理なし: MainActivity.kt（requestPermissions 皆無）/ EXTRA_URL: app/src/main/java/dev/knok/webtalk/ReadabilityService.kt:419 / UrlValidator: app/src/main/java/dev/knok/webtalk/UrlValidator.kt:22-27（unverified=0）
REALITY: already-done pass — git log --grep sourceUrl: ヒット無し・git log --grep retryUrl: T7 導入（PR B2） Receipt: fead968
REALITY: surface-check pass — 新規 CLI/ルートなし。framework API は repo 内既存使用で検証: startForegroundService app/src/main/java/dev/knok/webtalk/ShareActivity.kt:65 / requestPermissions app/src/main/java/dev/knok/webtalk/ShareActivity.kt:42 / EXTRA_URL app/src/main/java/dev/knok/webtalk/ReadabilityService.kt:419
REALITY: binding-decisions pass — gstack-decision-search --scope branch: 空 / PLAN-url-input.md 内に ## Binding decisions 節なし Receipt: PLAN-url-input.md:1
REALITY: numbers pass — 変更 5ファイル [measured: plan] / 改名 9箇所 [measured: grep] / MAX_URL_LENGTH=2000 [measured: app/src/main/java/dev/knok/webtalk/UrlValidator.kt:22]
REALITY: deferred-asks pass — linked issue 無し（deferred 項目は全て PLAN-url-input.md「実装しないこと」に列挙） Receipt: PLAN-url-input.md:68
REALITY: pr-count pass — 1 PR（ship-policy.json 無し → default） Receipt: PLAN-url-input.md:93
```

### 0C Dream State Mapping

```
CURRENT STATE                THIS PLAN                    12-MONTH IDEAL
共有 intent が唯一の入口 ---> 任意 URL を直接入力可 ----> 履歴・再開・ハイライト同期付き
再生中の URL 非表示           再生中も URL 表示          スタンドアーンの読み上げリーダー
```

### 0G SELECTIVE EXPANSION（cherry-pick ceremony・auto-decide）

HOLD checks: ①複雑性 — 5ファイル・新 class/service 0 → パス。②最小変更 — 許可フロー（Q14）は唯一削れるがユーザー確定 → keep。③invariant — retry()/openLoginWithRetryUrl() の改名後動作・render の focus ガード → 0I/Sections で検証。

| # | Proposal | Effort | Decision | Rationale |
|---|----------|--------|----------|-----------|
| 1 | IME「Go」アクション | S | **ACCEPTED**（Q17） | 入力欄のある画面で Enter無反応は不自然。既存ハンドラを 1 行で呼ぶ |
| 2 | URL 入力履歴 | M | **DEFERRED** | 既存 TODOS「読み上げセッション履歴」に包含。新規 TODO ではなく既存行に 1 行追記 |
| 3 | クリップボード事前入力 | S | **SKIPPED** | v1 CEO plan「クリップボード検出 → 却下（プライバシー）」を尊重 |
| 4 | 空入力で「読む」disabled 化 | S | **SKIPPED** | 厳格モード（サイレント丢弃なし）と整合 → エラー状態表示に統一（F1） |
| 5 | クリア（×）ボタン | S | **SKIPPED** | YAGNI |

### 0H Spec Review Loop

pi host に Agent tool 無し → **inline substitute**（learning: pi-harness-no-agent-tool）。1 iteration・5次元レビュー:

1. **Completeness**: F1 —「失敗時はエラー状態」の具体経路未指定（ShareActivity の showError はフル画面差し替えで再生画面に合わない）→ **修正: `stateView` にメッセージ**（service 状態不変・次状態変化まで残る）
2. **Edge case**: F2 — onStart 再bind → addListener 即时同期 → render(sourceUrl=null) → setText("") で**ユーザー入力消し**（hasFocus ガードはフォーカス外取り逃がし）→ **修正: null/空スキップガード**
3. **Consistency**: F3 — 改名「7〜8箇所」→ **9箇所**に修正 [measured: grep]
4. **Clarity**: F4 — 許可フロー重複（ShareActivity と ~15行）→ **keep**（rule of three・2 call site のみ。3箇所目に抽出）

Score: **9/10**・PASS（全次元）。metrics 記録済み（iterations=1, found=4, fixed=4, remaining=0）。

### 0I Temporal Interrogation

```
HOUR 1 (foundations): 改名 9箇所の正確な位置・入力欄 ID・render フロー・ShareActivity の許可フロー复制。Q1〜Q17 に全て回答あり
HOUR 2-3 (core logic): (a) sourceUrl=null 時の setText 挙動 → null/空スキップガードで解決（F2）
                       (b) 不正 URL のエラー表示経路 → stateView（F1）
                       (c) IME Go → 同ハンドラ（Q17）
HOUR 4-5 (integration): (a) 再bind 即时同期による入力wipe → F2 で解消
                       (b) 回転時: EditText view state 自動保存 → 復元後 render が sourceUrl で上書きの可能性（同一 URL なので実害なし・許容）
                       (c) 「読む」連打 → startSession の generation 切れ（既存機構・app/src/main/java/dev/knok/webtalk/ReadabilityService.kt:141++generation）
HOUR 6+ (polish/tests): E2E 6項目・IDLE_HINT 文言・KDoc。自動テストは activity レベルで追加なし（manual E2E 方針・Section 6 参照）
```

### CEO DUAL VOICES — CONSENSUS TABLE

```
  Dimension                           Claude  Codex  Consensus
  1. Premises valid?                   OK      N/A    OK（inline のみ）
  2. Right problem to solve?           OK      N/A    OK
  3. Scope calibration correct?        OK      N/A    OK
  4. Alternatives sufficiently explored? OK    N/A    OK（grilling Q1〜Q16）
  5. Competitive/market risks covered? N/A     N/A    N/A（solo OSS・個人用途）
  6. 6-month trajectory sound?         OK      N/A    OK
CONFIRMED = N/A（Codex not_installed・pi host に Agent tool 無し → single-reviewer mode）
```

### Review Sections 1–10（inline・implementation-ready depth）

**Section 1: Architecture** — 新 component: `urlInput`（EditText）＋`readButton`（Button）を headline の上。`playUrl()` ハンドラ。render への sourceUrl 反映（双方向ではなく **service 一方向＋入力欄→service は EXTRA_URL 経由**）。

```
入力欄(urlInput) ─「読む」/IME Go─┐
                                  ▼
                        UrlValidator.validate
                         │Valid          │Invalid
                         ▼               ▼
              startForegroundService  stateView にエラー
                (EXTRA_URL)
                         ▼
              ReadabilityService.startSession
                         │ notifyStateChange
                         ▼
              render(sourceUrl) ─hasFocus&null不空─▶ urlInput.setText
```

新 stateful object なし（service の単一情報源のまま）。coupling: render が sourceUrl を読む — retry 経路が既に使同一个フィールドなので正当。Rollback: 単一 commit revert。Findings: なし（F1〜F4 は 0H で解決済み）。

**Section 2: Error & Rescue Map**

```
CODEPATH                | WHAT CAN GO WRONG              | RESCUED? | RESCUE ACTION        | USER SEES
------------------------|--------------------------------|----------|----------------------|------------------
playUrl() 検証          | 空・http 以外・2000超・malformed | Y        | stateView メッセージ  | エラー文言
playUrl() 許可          | POST_NOTIFICATIONS 拒否         | Y        | そのまま startService | 通知なし・再生継続
render() setText        | 入力中の上書き                  | Y        | hasFocus ガード       | 下書き保持
render() setText        | 再bind(null) での入力 wipe      | Y        | null/空スキップ       | 入力保持
playUrl() 連打          | 重複セッション                  | Y        | generation 切れ（既存）| 単一セッション
```

Catch-all なし。rescue は全て user-visible。GAP: 0。

**Section 3: Security** — EditText の URL は共有経路と同じ `UrlValidator`（2000字・http/https・malformed）を通過 → 新 attack surface なし（WebView が任意 URL を読む surface は共有経路から既存）。URL のフル表示: ローカル画面のみ・Q11 確定（TalkBack/スクリーンショットはユーザー決定）。秘密情報なし。Findings: なし。

**Section 4: Data Flow & Interaction** — .shadow paths: 空入力→EMPTY エラー / 2000字超→TOO_LONG / focus 中 state 変化→skip（次の state 変化で反映・許容）/ null sourceUrl→setText 省略。INTERACTION: 連打（generation）・画面遷移（service 継続・既存）・戻りボタン（unbind・既存）・フォーカス競合（ガード）。**F2 を発見したセクション**（再bind wipe）→ 0H で修正済み。未処理 edge: なし。

**Section 5: Code Quality** — 許可フロー重複（ShareActivity.kt:34-58 vs 新 MainActivity 側 ~15行）: **keep**（2 call site・rule of three・3箇所目で抽出）。命名: sourceUrl は「何をするか」命名的で良い。cyclomatic: playUrl() は分岐 3〜4（validate 4 reason は when 式）→ 閾値内。Findings: F4（resolved）。

**Section 6: Test Review** —

```
NEW THING              | TEST TYPE     | 計画内? | 備考
UrlValidator（新経路）  | Unit          | ✓既存11件 | 関数同じ・再実行のみ
playUrl 全体           | System E2E    | ✓.manual 6項目 | activity テスト基盤なし
render 反映＋ガード     | System E2E    | ✓.manual 2,3 | hasFocus/null skip
IME Go                 | System E2E    | ✓.manual 6  | Q17
```

Ambition check: 2am テスト = E2E 6項目 / hostile QA = focus guard＋再bind wipe（E2E 3）/ chaos = 連打（generation 既存）。Pyramid: service/extractor の connected 既存＋activity は manual（espresso 基盤追加は YAGNI・妥当）。Flakiness: manual のみ・リスクなし。GAP: 0（manual 方針を承認）。

**Section 7: Performance** — setText は state 変化時のみ・O(1)。新データ構造なし。DB なし。Slow path なし。Findings: 0。

**Section 8: Observability** — service は state 変化を Log（WebtalkService タグ・host-only 方針）。playUrl → startSession は service ログで追跡可。検証失敗時のみログ無しだが ShareActivity#showError も同样（既存一貫性・ finding 扱いにせず note）。3週間後のデバッグ: 可能（state ログ＋画面状態）。Findings: 0（note 1）。

**Section 9: Deployment** — 単一 APK・migration なし・feature flag 不要・rollback = revert。F-Droid: versionName bump は ship 時既存プロセス。Post-deploy smoke: 共有＋手入力各 1回。Findings: 0。

**Section 10: Long-Term Trajectory** — Reversibility: **5/5**（改名は mechanical・UI は追加のみ）。Debt: 許可フロー重複 1件（note）。1-year question: 新エンジニアに説明不要。Next: 履歴（TODOS P2）が自然な次の着地。Findings: 0。

**Section 11: Design** — `SKIPPED (no UI scope)` — Phase 0 scope tool `uiRequired=false`（uiMatches=0）。補償: TODOS「UI 目視チェック（Eミュレ）」既存方針（実装後 uiautomator dump＋PNG ピクセル解析）。

### NOT in scope

- クリップボード事前入力（**SKIPPED**: v1 CEO plan のプライバシー却下を尊重）
- 空入力で「読む」disabled 化（**SKIPPED**: 厳格モード不変・エラー状態表示に統一）
- クリア（×）ボタン（**SKIPPED**: YAGNI）
- URL 入力履歴（**DEFERRED**: 既存 TODOS「読み上げセッション履歴」に包含）
- LoginWebViewActivity の読み上げ連携（**DEFERRED**: Q1 で役割限定済み）
- host-only URL 表示（**SKIPPED**: Q11 フル URL 決定）
- ADR（**SKIPPED**: Q7 — hard-to-reverse/surprising/trade-off 各ゼロ）

### What already exists

- `UrlValidator.validate()`（UrlValidator.kt:27）— 検証そのまま再利用
- `ReadabilityService.EXTRA_URL` 経路（ReadabilityService.kt:129,419）— 起動経路そのまま再利用
- `NotificationPermission`（ShareActivity.kt:37-45）— 許可フローの複製元
- `render()`/`PlayerStateListener`（MainActivity.kt:113-137）— sourceUrl 反映は拡張のみ
- `retry()`/`openLoginWithRetryUrl()`（MainActivity.kt:146-161）— 改名参照のみ
- 速度循環・generation 切れ・失敗通知 — 無変更

### Dream state delta

この plan 後: 「共有専用」→「スタンドアーン入力可・再生中も URL 追跡可」。12-month ideal（履歴・ハイライト・エンジン選択）への距離は 1 歩短縮。残は TODOS 4項目。

### Error & Rescue Registry（実装_ready・method レベル）

Section 2 の table がそのまま registry（5行・GAP 0）。

### Failure Modes Registry

```
CODEPATH          | FAILURE MODE          | RESCUED? | TEST?      | USER SEES?      | LOGGED?
------------------|-----------------------|----------|------------|-----------------|---------
playUrl() 検証     | invalid URL           | Y        | E2E manual | stateView 文言  | —（ShareActivity 同样）
playUrl() 許可     | 拒否                  | Y        | E2E manual | 通知なし・再生継続 | service log
render() setText  | 入力中上書き           | Y        | E2E manual | 下書き保持       | —
render() setText  | 再bind(null) wipe     | Y        | E2E manual | 入力保持         | —
playUrl() 連打     | 重複セッション         | Y        | 既存       | 単一セッション    | service log
改名（9箇所）      | compile break         | Y        | build      | —               | —
```

CRITICAL GAPS: **0**

### Scope Expansion Decisions

- Accepted: IME「Go」アクション（Q17）
- Deferred: URL 入力履歴（既存 TODOS 包含）
- Skipped: クリップボード / disabled 化 / クリアボタン / host-only 表示 / ADR

### Diagrams produced

1. System architecture（Section 1） 2. Data flow with shadow paths（Section 4・0I） 3. Error flow（Section 2）。State machine: 新なし（service の既存）。Deployment/rollback: 単一 commit revert のため図省略（Section 9）。

### Stale Diagram Audit

activity_main.xml / MainActivity.kt / PlayerController.kt / ReadabilityService.kt / GLOSSARY.md 内の ASCII 図: 無し（KDoc の文章のみ）。stale: 0。

### Decision ledger

| ID | Owner | Contract/evidence | Current | Proposed | Status | Approval & scope |
|----|-------|-------------------|---------|----------|--------|------------------|
| D1 | Q1 | 入力欄置き場所 | MainActivity | LoginWebViewActivity 共有 | approved | grilling Round 1 =a |
| D2 | Q2 | service 起動経路 | EXTRA_URL 直接 | ShareActivity 経由 | approved | grilling Round 1 =a |
| D3 | Q3 | URL 検証 | UrlValidator 同一 | 裸ドメイン補完 | approved | grilling Round 1 =a |
| D4 | Q4/Q16 | GLOSSARY | 指定された | 共有された | approved | grilling Round 1 =a |
| D5 | Q5 | 入力欄表示 | 常時 | 切替 | approved | grilling Round 1 =a |
| D6 | Q6 | R.id.login | 残す | 削除 | approved | grilling Round 1 =a |
| D7 | Q7 | ADR | 書かない | 書く | approved | grilling Round 1 =a |
| D8 | Q8 | retryUrl 改名 | sourceUrl | 据え置き | approved | grilling Round 2 =b |
| D9 | Q9 | 反映方式 | setText+hasFocus | 別 TextView | approved | grilling Round 2 =a |
| D10 | Q10 | 押下後入力欄 | 残す | クリア | approved | grilling Round 2 =a |
| D11 | Q11 | 表示形式 | フル URL | host-only | approved | grilling Round 2 =a |
| D12 | Q12 | 配置 | headline の上 | 画面下部 | approved | autoplan 推奨（Round 3） |
| D13 | Q13 | 起動 | startForegroundService(EXTRA_URL) | ShareActivity 経由 | approved | autoplan 推奨（Round 3） |
| D14 | Q14 | 許可フロー | ShareActivity 同型追加 | 追加しない | approved | autoplan 推奨（Round 3） |
| D15 | Q15 | IDLE_HINT | 更新 | 据え置き | approved | autoplan 推奨（Round 3） |
| D16 | F1 | エラー表示 | stateView | フル画面差し替え | approved | 0H spec review（auto-decide） |
| D17 | F2 | null/空スキップ | ガード追加 | なし | approved | 0H spec review（auto-decide） |
| D18 | F3 | 改名箇所数 | 9箇所 | 7〜8箇所 | approved | 0H spec review（measured） |
| D19 | F4 | 許可フロー重複 | keep（rule of three） | 抽出 | approved | 0H spec review（auto-decide） |
| D20 | Q17 | IME Go | ACCEPTED | skip | approved | 0G cherry-pick（auto-decide） |
| D21 | 履歴 | URL 入力履歴 | DEFERRED（既存 TODOS） | 新設 | approved | 0G cherry-pick（auto-decide） |
| D22 | E2E | 自動テスト | manual E2E 6項目 | activity test 基盤 | approved | Section 6（auto-decide） |

Approval readiness: **PASS**（D1〜D22 全 row・回答参照 or auto-decide 権限記録済み）

### Implementation Tasks

Synthesized from this review's findings. Run with Claude Code or Codex; checkbox as you ship.

- [ ] **T1 (P1, human: ~1h / CC: ~10min)** — rename — `retryUrl` → `sourceUrl`（9箇所: ReadabilityService 2 / PlayerController 3 / MainActivity 4）
  - Surfaced by: Q8（D8）
  - Files: app/src/main/java/dev/knok/webtalk/{PlayerController,ReadabilityService,MainActivity}.kt
  - Verify: `./gradlew :app:assembleDebug` ＋ `grep -rn retryUrl app/src/main` = 0件
- [ ] **T2 (P1, human: ~1h / CC: ~10min)** — layout — `headline` の上に URL 入力欄（EditText・textUri・actionGo）＋「読む」ボタン
  - Surfaced by: Q1/Q5/Q11/Q12/D20
  - Files: app/src/main/res/layout/activity_main.xml
  - Verify: build ＋ uiautomator dump で最上部に存在確認
- [ ] **T3 (P1, human: ~2h / CC: ~15min)** — MainActivity — `playUrl()`: validate → stateView エラー（D16）→ 許可フロー（D14）→ startForegroundService(EXTRA_URL)
  - Surfaced by: Q2/Q3/Q13/Q14/F1
  - Files: app/src/main/java/dev/knok/webtalk/MainActivity.kt
  - Verify: 実機 E2E 1・4
- [ ] **T4 (P1, human: ~1h / CC: ~10min)** — render — `setText(sourceUrl)` ＋ hasFocus ガード ＋ null/空スキップ（D17）
  - Surfaced by: Q9/F2
  - Files: app/src/main/java/dev/knok/webtalk/MainActivity.kt
  - Verify: 実機 E2E 2・3
- [ ] **T5 (P2, human: ~30min / CC: ~5min)** — 文言 — IDLE_HINT 更新（Q15）＋ class KDoc 更新
  - Surfaced by: Q15
  - Files: app/src/main/java/dev/knok/webtalk/MainActivity.kt
  - Verify: 目視（Eミュレ）
- [ ] **T6 (P2, human: ~15min / CC: ~5min)** — GLOSSARY —「共有された」→「指定された」（D4）
  - Surfaced by: Q4/Q16
  - Files: GLOSSARY.md
  - Verify: `grep 共有された GLOSSARY.md` = 0件
- [ ] **T7 (P2, human: ~30min / CC: ~5min)** — IME「Go」— actionGo ＋ OnEditorActionListener で「読む」と同義（D20/Q17）
  - Surfaced by: 0G cherry-pick
  - Files: app/src/main/res/layout/activity_main.xml / MainActivity.kt
  - Verify: 実機 E2E 6
- [ ] **T8 (P2, human: ~1h / CC: ~10min)** — E2E — 実機 6項目チェックリスト実行
  - Surfaced by: Section 6（D22）
  - Files: （手動）
  - Verify: E2E 1〜6 全 pass

### Completion Summary

```
  +====================================================================+
  |            MEGA PLAN REVIEW — COMPLETION SUMMARY                   |
  +====================================================================+
  | Mode selected        | SELECTIVE EXPANSION                     |
  | System Audit         | master=fead968・stash 0・in-flight PR 0・TODOS 9項目 |
  | Step 0               | SEL.EXPANSION・0D 新 choice 0・0G 5提案（1 accept/1 defer/3 skip） |
  | Section 1  (Arch)    | 0 issues found                           |
  | Section 2  (Errors)  | 5 error paths mapped, 0 GAPS             |
  | Section 3  (Security)| 0 issues found, 0 High                   |
  | Section 4  (Data/UX) | 5 edge cases mapped, 0 unhandled（F2 発見→解決） |
  | Section 5  (Quality) | 1 issue found（F4 重複→keep）            |
  | Section 6  (Tests)   | Diagram produced, 0 gaps（manual E2E 方針承認） |
  | Section 7  (Perf)    | 0 issues found                           |
  | Section 8  (Observ)  | 0 gaps found（note 1: 検証失敗ログ無し・既存一貫） |
  | Section 9  (Deploy)  | 0 risks flagged                          |
  | Section 10 (Future)  | Reversibility: 5/5, debt items: 1（許可フロー重複） |
  | Section 11 (Design)  | SKIPPED (no UI scope)                    |
  +--------------------------------------------------------------------+
  | NOT in scope         | written (7 items)                        |
  | What already exists  | written                                  |
  | Dream state delta    | written                                  |
  | Error/rescue registry| 5 rows, 0 CRITICAL GAPS                  |
  | Failure modes        | 6 total, 0 CRITICAL GAPS                 |
  | TODOS.md updates     | 1 item（既存履歴項目に 1 行追記）         |
  | Scope proposals      | 5 proposed, 1 accepted（+D21 defer）     |
  | CEO plan             | written（~/.gstack/projects/.../2026-12-17-url-input.md） |
  | Outside voice        | codex not_installed + Agent tool 無し → unavailable（single-reviewer） |
  | Lake Score           | N/A（10/10 選択肢付きの未回答 question なし） |
  | Diagrams produced    | 3 (architecture / data flow / error flow) |
  | Stale diagrams found | 0                                        |
  | Unresolved decisions | 0                                        |
  | Reality rows         | 7/7 rows (PLAN_REALITY), 0 unverified    |
  +====================================================================+
```

### Accepted requirements

<!-- autoplan-accepted:ceo -->
- **T1 改名**: `PlayerState.retryUrl` → `sourceUrl`（9箇所: ReadabilityService 2 / PlayerController 3 / MainActivity 4・KDoc 含む）。検証: assembleDebug + `grep -rn retryUrl app/src/main` = 0件
- **T2 layout**: `headline` の上に URL 入力欄（EditText・inputType=textUri・imeOptions=actionGo）＋「読む」ボタン（常時表示・Q5/Q11/Q12）
- **T3 playUrl()**: validate（Q3）→ 不正時 `stateView` にエラーメッセージ（D16・service 状態不変）→ `NotificationPermission.shouldRequest` 未許可なら `requestPermissions`（Q14・拒否でも開始）→ `startForegroundService(EXTRA_URL)`（Q13）
- **T4 render 反映**: `setText(sourceUrl)` ＋ `hasFocus()` ガード（Q9）＋ **null/空スキップ**（D17・再bind 即时同期での入力 wipe 防止）
- **T5 文言**: IDLE_HINT が手入力も案内（Q15）＋ class KDoc 更新
- **T6 GLOSSARY**: 「共有された」→「指定された」（Q4/Q16）
- **T7 IME「Go」**: actionGo + OnEditorActionListener で「読む」と同義（Q17/D20）
- **T8 手動 E2E 6項目**: ①入力→読む→開始 ②再生中 URL 表示 ③focus ガード＋再bind 後入力保持 ④不正 URL で stateView エラー ⑤許可/拒否どちらでも再生継続 ⑥IME Go
- **TODOS 追記**: 既存「読み上げセッション履歴」項目の Context に「URL 直接入力には入力欄履歴の要求も含む」1 行（D21 defer・**反映済み**）
<!-- /autoplan-accepted:ceo -->

### Eng Review (Phase 3)

**Scope Challenge** — A: 全 sub-problem を既存コードにマップ（UrlValidator / EXTRA_URL 経路 / NotificationPermission / render・Listener）。**B: skipped**（変更 5ファイル < 8・新 class/service 0 < 2）。C: **No issues found** → `scope accepted as-is`。Search check: 新 architectual pattern なし（EditText + startForegroundService は repo 既存 pattern）— "Search unavailable — proceeding with in-distribution knowledge only"（pi host・Aside 無し）。TODOS cross-ref: 履歴項目（defer 済み）/ UI 目視チェック（Design skip 補償）。Distribution: 単一 APK・F-Droid versionName bump は ship 時既存プロセス。

**REALITY rows (eng)**

```
REALITY: premise-table pass — playUrl 新 caller: PLAN-url-input.md（提案・既存 caller は app/src/main/java/dev/knok/webtalk/ShareActivity.kt:34-58）/ retryUrl 全状態 flow: app/src/main/java/dev/knok/webtalk/ReadabilityService.kt:386 / テスト側 retryUrl 参照なし: grep app/src/test app/src/androidTest = 0件（unverified=0）
REALITY: already-done pass — sourceUrl 未実装: git log --grep sourceUrl ヒット無し / 変更 5ファイルは master 未変更: git diff master --stat = 空 Receipt: fead968
REALITY: surface-check pass — 新規 CLI/ルートなし。framework API は既存使用で検証: startForegroundService app/src/main/java/dev/knok/webtalk/ShareActivity.kt:65 / requestPermissions app/src/main/java/dev/knok/webtalk/ShareActivity.kt:42 / imeOptions は LoginWebViewActivity の urlInput で使用確認可
REALITY: binding-decisions pass — gstack-decision-search --scope branch: 空 / plan に ## Binding decisions 節なし Receipt: PLAN-url-input.md:1
REALITY: numbers pass — 変更 5ファイル [measured: plan] / 改名 9箇所 [measured: grep 2026-12-17] / MAX_URL_LENGTH=2000 [measured: app/src/main/java/dev/knok/webtalk/UrlValidator.kt:22]
REALITY: deferred-asks pass — linked issue 無し Receipt: PLAN-url-input.md:68
REALITY: pr-count pass — 1 PR（ship-policy.json 無し → default） Receipt: PLAN-url-input.md:93
```

**Section 1: Architecture** — design-twice: 新 module/service/package/boundary 無し（既存 MainActivity + service への拡張）→ 第二形状は不要（1行記録）。依存グラフ:

```
MainActivity
  ├── urlInput(EditText) ──「読む」/IME Go──▶ playUrl()
  │                                         ├── UrlValidator.validate（既存・unit 11件）
  │                                         ├── NotificationPermission（既存・ShareActivity と同型）
  │                                         └── startForegroundService(EXTRA_URL)（既存経路）
  └── render(PlayerState) ◀── listener ── ReadabilityService（単一情報源・lastUrl→sourceUrl）
```

Red flags 8 件スクリーニング: **#6 two ways to do one task** のみ該当候補 — 通知許可フローが ShareActivity#beginSession と新 playUrl 側で二重化。处置: **keep**（D19・rule of three・2 call site・抽出しても net ~5 行）。#5 split ownership: sourceUrl の owner は service の lastUrl のみ（画面は表示キャッシュ）→ 非該当。残 6 件非該当。Findings: 0（#6 は D19 引用）。

**Section 2: Code Quality** — Shared-code rubric: 許可フロー抽出 opportunity — callers: ShareActivity.kt:34-58（既存・verified）＋ MainActivity#playUrl（**提案 caller・eng plan review 許容**・ラベル付）。Savings 見積: removed ~15 / added ~10（helper + 呼び出し置換）/ **net ~5 行** → 「benefits do not justify the abstraction」で **reject**（D19 確認）。命名: sourceUrl は動詞なし名詞で適切。error handling: playUrl invalid 4 reason → stateView（D16）。edge: 2000 字超は EditText に maxLength 制約なしだが validator が TOO_LONG 捕捉（既存 ShareActivity と同挙動・変更不要）。Cyclomatic: playUrl 分岐 3〜4 → 閾値内。**Findings: 1**（shared-code 重複 → keep・D19）。

**Section 3: Test Review** — Framework detection: `RUNTIME:jvm BUILD:gradle`（build.gradle.kts）+ JUnit unit（app/src/test）+ connected androidTest（app/src/androidTest）。**Regression rule**: 改名 retryUrl→sourceUrl の既存テスト影響 → `grep -rn retryUrl app/src/test app/src/androidTest` = **0件** → 回帰リスクなし（ReadabilityServiceBindTest は uiState 中心）。

```
CODE PATHS                                          USER FLOWS
[+] MainActivity#playUrl()                          [+] URL 入力→読み上げ
  ├── UrlValidator.validate（既存）                   ├── [GAP→E2E] 入力→読む→開始（E2E①）
  │   ├── [★★★ TESTED] unit 11件（UrlValidatorTest） ├── [GAP→E2E] 再生中 URL 表示（E2E②）
  │   ├── [GAP] Invalid 4 reason → stateView          ├── [GAP→E2E] focus/再bind 入力保持（E2E③）
  │   └── [GAP] Valid → 許可フロー                    ├── [GAP→E2E] 不正 URL エラー（E2E④）
  ├── NotificationPermission（既存）                  ├── [GAP→E2E] 許可/拒否 再生継続（E2E⑤）
  │   └── [GAP] 拒否→開始（新 caller）                └── [GAP→E2E] IME Go（E2E⑥）
  └── startForegroundService(EXTRA_URL)（既存）
[+] MainActivity#render() sourceUrl 反映
  ├── [GAP] hasFocus ガード
  └── [GAP] null/空スキップ
[+] ReadabilityService#startSession（既存・無変更）
  └── [★★ TESTED] ReadabilityServiceBindTest（generation 含む）

COVERAGE: 新経路 0/6 auto（activity test 基盤なし→D22 手動 E2E） | 既存: unit ★★★ + connected ★★
```

GAP 处置: activity レベル 6 項目は **D22（手動 E2E 6項目・CEO Section 6 で承認）** が正確にカバー。espresso/activity test 基盤追加は YAGNI（1 feature・5ファイル）。Test Plan Artifact: `~/.gstack/projects/ad-webtalk/knok-master-eng-review-test-plan-20261217-113900.md`（value card 7 枚付き）。LLM/eval scope: なし。**Findings: 1 gap**（→D22）。

**Section 4: Performance** — setText は state 変化時のみ O(1)・main thread。新データ構造/ループ/DB/キャッシュなし。slow path なし（hot path ではない）。**Findings: 0**。

**ENG DUAL VOICES — CONSENSUS TABLE**

```
  Dimension                           Claude  Codex  Consensus
  1. Architecture sound?               OK      N/A    OK
  2. Test coverage sufficient?         OK      N/A    OK（D22）
  3. Perf risks + budget/bench named?  N/A     N/A    N/A（hot path なし）
  4. Security threats covered?         OK      N/A    OK（新 surface なし）
  5. Error paths handled?              OK      N/A    OK
  6. Deployment risk manageable?       OK      N/A    OK（単一 APK）
CONFIRMED = N/A（Codex not_installed・pi host Agent tool 無し → single-reviewer mode）
```

**Outside Voice (eng)**: codex not_installed → native fallback 経路も pi host に Agent/TaskStop/run_in_background 無し → **unavailable**（OUTSIDE_VOICE_UNAVAILABLE）。review-log 記録済み。

**Failure Modes Registry (eng)**

```
CODEPATH              | FAILURE MODE         | RESCUED? | TEST?       | USER SEES?     | LOGGED?
----------------------|----------------------|----------|-------------|----------------|---------
playUrl() invalid     | 4 reason             | Y        | E2E④       | stateView 文言 | —（ShareActivity 同样）
playUrl() 許可拒否    | NotificationDenied   | Y        | E2E⑤       | 通知なし・再生継続 | service log
render() setText      | focus 中上書き        | Y        | E2E③       | 下書き保持      | —
render() setText      | 再bind(null) wipe    | Y        | E2E③       | 入力保持        | —
playUrl() 連打         | 重複セッション        | Y        | 既存★★     | 単一セッション   | service log
改名 9箇所             | compile break        | Y        | build       | —              | —
```

critical gaps: **0**（全行 RESCUED=Y）。

**NOT in scope (eng)**: activity test 基盤（espresso）追加（D22: 手動 E2E）/ 許可フロー helper 抽出（D19: rule of three）/ EditText maxLength 制約（validator 捕捉・既存同挙動）/ URL 入力履歴（D21: 既存 TODOS）。

**What already exists (eng)**: UrlValidator（unit 11件・reuse）/ EXTRA_URL 経路（ShareActivity.kt:65・reuse）/ NotificationPermission（reuse）/ render・Listener（拡張）/ generation 切れ（無変更・連打を捕捉）/ ReadabilityServiceBindTest（回帰・無変更）。

**Parallelization**: Sequential implementation, no parallelization opportunity（単一 primary module・workstream 1）。

**Worktree strategy**: 単一 lane（rename → layout → MainActivity → 文言 → GLOSSARY → E2E は逐次・依存鎖）。

**Unresolved decisions (eng)**: なし（D1〜D22 全 row・disposition は D19/D22 引用）。

**Approval readiness (eng): PASS** — 全 remedy が D1〜D22 の既存承認または autoplan auto-decide 権限を引用（新 decision 0 件）。

### Accepted requirements（eng）

<!-- autoplan-accepted:eng -->
- **scope accepted as-is**（B skipped: 5ファイル < 8・新 class 0 < 2・新 decision 0）
- **shared-code 抽取 reject**（D19 確認）: 許可フロー helper 抽出は net ~5 行で abstraction 割に合わない → 2 caller 目（3箇所目）で再検討
- **activity レベル test GAP は D22（手動 E2E 6項目）でカバー**: espresso/activity test 基盤は追加しない（YAGNI）
- **Test Plan Artifact**: `~/.gstack/projects/ad-webtalk/knok-master-eng-review-test-plan-20261217-113900.md`（value card 7 枚・E2E①〜⑥ + 回帰 3 項目）
- **Regression rule 充足**: 改名 retryUrl→sourceUrl のテスト側参照 0件（grep 2026-12-17）→ ReadabilityServiceBindTest 等は無変更で回帰担保
- **T1〜T8 実行順（単一 lane）**: T1 改名 → T2 layout → T3 playUrl → T4 render → T5 文言 → T6 GLOSSARY → T7 IME Go → T8 実機 E2E
<!-- /autoplan-accepted:eng -->

## GSTACK REVIEW REPORT

| Review | Trigger | Why | Runs | Status | Findings |
|--------|---------|-----|------|--------|----------|
| CEO Review | `/autoplan` Phase 1 | Scope & strategy | 1 | CLEAR | 5 proposals, 1 accepted, 1 deferred |
| Outside Review | codex-plan-review（autoplan Phase 1+3） | Independent 2nd opinion | 0 | unavailable | codex CLI not installed・pi host に Agent tool 無し → no completed external review |
| Eng Review | `/autoplan` Phase 3 | Architecture & tests (required) | 1 | ISSUES OPEN | 2 issues, 0 critical gaps（both mapped: D19 keep・D22 手動 E2E） |
| Design Review | — | UI/UX gaps | 0 | — | skipped（no UI scope: uiRequired=false） |
| DX Review | — | Developer experience gaps | 0 | — | skipped（no DX scope: dxRequired=false） |

**OUTSIDE COVERAGE:** codex・phase=ceo/plan-review と eng/plan-review・両方 not_installed（probe 診断）＋ native fallback も Agent/TaskStop tool 無し（pi harness）→ unavailable。no completed external review。

**VERDICT:** CEO CLEARED ＋ ENG ISSUES OPEN（mapped work・disposition は D19/D22 の既存承認引用・critical gaps 0・unresolved 0）— **ready to implement**（Phase 4 Final Approval Gate へ）。

**UNRESOLVED DECISIONS:**
- なし（D1〜D22 全 row 解決・approval readiness PASS ×2 phase）

NO UNRESOLVED DECISIONS

