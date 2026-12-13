# Webtalk 実装計画

## Implementation plan

## 概要

URLを共有すると、そのページの**本文**だけを音声で読み上げるAndroidアプリ「Webtalk」。
共有元アプリから `ACTION_SEND` / `ACTION_VIEW` でURLを受け取り、ヘッドレスWebViewでページをレンダリングし、Readability.jsで本文を抽出して `TextToSpeech` で読み上げる。画面ロックや他アプリ遷移をまたいで継続する。

## 確定済みドキュメント

- `GLOSSARY.md` — 本文 / 抽出 / 読み上げ / 読み上げセッション（用語の定義）
- `docs/adr/0001-local-readability-extraction.md` — 抽出方式の決定と却下案
- `docs/adr/0002-nano-fallback-extraction.md` — 抽出失敗時フォールバック（オンデバイス Gemini Nano）の決定
- `docs/adr/0003-login-webview-shared-cookies.md` — ログイン付きページ対応方式（アプリ内 WebView＋共有 cookie・v2 拡張）
- `~/.gstack/projects/ad-webtalk/ceo-plans/2026-12-08-webtalk-v1.md` — CEO plan（スコープ決定）

## スコープ

### v1 に入れるもの

1. **共有受け取り**: `ACTION_SEND`(text/plain) と `ACTION_VIEW`(http/https) のintent-filter。URLとして検証できないテキストは即エラー状態（サイレント丢弃なし）
2. **ページ読み込み**: ヘッドレスWebViewでURLを直接読み込み。レンダリング完了待ち（network-idle相当＋最大20秒タイムアウト）。抽出完了後はWebViewを破棄（メモリ）
3. **本文抽出**: Mozilla Readability.js（vendored）をWebViewにinjectし、**本文**（見出し＋段落・引用・リスト・コード、文書順）をテキストとして取得。画像・キャプション・ナビ・広告・フォームは無視。抽出結果が空ならエラー状態
4. **抽出フォールバック**: 抽出失敗・空結果のときオンデバイスの Gemini Nano（ML Kit GenAI API, text-only）で再抽出（ADR 0002）。Nano 非対応機では沈黙せず「フォールバック不可」を報告して従来エラー動作
5. **読み上げ**: `TextToSpeech`（OS標準エンジン、日本語対応ボイスを想定。エンジン不在はエラー報告）で長文を文境界（。！？）で分割して連続読み上げ。読み上げセッションはURLごとに独立、開始時は前のセッションを中断
6. **バックグラウンド継続**: フォアグラウンドサービス（type=mediaPlayback）＋MediaSessionCompat。メディア通知にヘッドライン・再生/一時停止/速度調整。Android 13+では POST_NOTIFICATIONS ランタイム許可を要求（拒否時は画面で操作継続・再生は継続）
7. **単一の再生画面**: 見出し・再生/一時停止・速度調整（0.75x〜2x）・読み込み/再生/失敗の状態表示。**速度設定は永続化**（SharedPreferences）
8. **失敗時**: 画面にエラー状態＋再試行ボタン。アプリがバックグラウンドでの失敗は通知1本で報告

### v1 に入れないもの（明示的に外す）

- 履歴（読み上げセッション一覧）→ TODOS.md
- ページ内スクロール連携（再生位置と本文ハイライト同期）→ TODOS.md
- ログイン付きページ対応 → **v2 拡張として計画中（下記「ログイン付きページ対応（v2 拡張）」節＋ADR-0003 参照）**
- 多言語UI、オフラインボイス管理、音声エンジン選択UI → TODOS.md（エンジン選択）/ 却下（他）
- クリップボード検出による自動読み上げ → 却下（プライバシー）

## ログイン付きページ対応（v2 拡張・計画中）

> v1 では明示的に外している（「v1 に入れないもの」参照）。2026-12-11 の grill で確定した設計を記録する。決定は **ADR-0003** 参照。

### 課題
ログインを要するサービス（**ログイン wall／認証 wall**・従量制ペイウォールはスコープ外、Q2 決定）の記事は、v1 のヘッドレス読み込みでは**本文**を抽出できず→読み上げ失敗または lead のみ抽出。自分がログインできるサービスの記事を読みたい。

### 決定（詳細は ADR-0003）
**アプリ内 WebView＋共有 CookieManager**。抽出パイプライン（ArticleLoader → ReadabilityExtractor）は**無変更**。
- 新規**ログイン画面**（可視・操作可能な WebView、`LoginWebViewActivity`）を追加: ユーザーが手動ログイン、**任意の URL を開ける**（前受けログインのため）。
- ログイン後の cookie/localStorage はアプリの**共有 cookie ストア**（既定 CookieManager・プロセス全体・永続）に書かれる。既存のヘッドレスローダー（HeadlessWebViewLoader）も同じストアを参照する。
- → **一度ログインすれば、既存の「共有→読込→抽出→読み上げ」が該当サイトで自動成功**（抽出側は無変更）。

### 🔴 最重要制約: SSO は動かない
Google/Facebook/Apple（SSO）ログインは WebView 内 OAuth をプロバイダが block（`disallowed_useragent`）し、**手動操作でも回避不可**。よって本方式が対応するのは**メール＋パスワード（or トークン）ログイン**のサービスのみ。SSO のみサービスは TTS 到達不可。（日本の有料サービスはほぼメールログイン対応）

### 構成要素
1. **ログイン画面（`LoginWebViewActivity`）**: URL bar（入力＋開く）＋戻る／進む＋WebView。任意の URL を開ける（http/https 検証は既存 `UrlValidator` 流用）。設定: javaScript/domStorage/safeBrowsing 有効、**サードパーティ cookie 有効**。cookie は**画面 pause/destroy 時 `flush()` で永続化**（アプリは『ログイン完了』を検知できないため『ログイン後』は不可）。**セキュリティ強化**（ヘッドレスより攻撃面の大きいミニブラウザになる）: `setAllowFileAccess(false)`／`setAllowContentAccess(false)`、**SSL エラーを黙許しない**、ログは host のみ。画面に**『SSO（Google/Facebook/Apple）ログインは非対応』と明示**。
2. **入口（2種）**:
   - **前受け**: `MainActivity` の常設ボタン → ログイン画面（URL bar 空から任意 URL 入力）。
   - **反応型**: 検知（下記）発火時「ログインが必要かもしれません」＋「ログイン画面を開く」ボタン → ログイン画面（paywall URL 事前入力）。
3. **検知**: **抽出が空**（強いシグナル・偽陽性少）→ 「ログインが必要かもしれません（**SSO ログインは非対応**）」として上記を提示。<200字閾値は偽陽性（短い正当ページ・エラページ）が多いため**空のみで開始・閾値は調整可能**にする。本命の login wall マーカー検知（サイト毎）は後続。
4. **ログイン後トリガー**: **`MainActivity` の「再試行」を流用**（既存 retryUrl 機構）。ログイン後に cookie 付きでヘッドレス再読込→成功。**ログイン画面内に読み上げボタンは置かない**（新 service 入口が要るため後続拡張に切り出し）。

### プライバシー
cookie/localStorage は**アプリ内サンドボックス内**（既存方針整合・外部送信なし）。ログは host のみ（既存方針）。資格情報は横断しない（入力はページ側が処理）。

### PR 分割
1. **① ログイン画面＋入口**: `LoginWebViewActivity`（URL bar／ナビ／WebView／**セキュリティ強化**／**pause/destroy 時 flush**）＋`MainActivity` 常設ボタン（前受けログイン）。**検証**: URL unit＋**ヘッドレス側がログイン時 localStorage を読める実機検証**＋**cookie fixture test**＋実機手動。**✅ 2026-12-13 実機検証済み**: Nikkei（日経 Val・メール＋パスワード）でログイン→cookie 共有→ヘッドレス抽出→paywall 記事読み上げ成功（E1 含め確認）。targetSdk=35 edge-to-edge のため root に `fitsSystemWindows` 必須（PR #23 で修正）。
2. **② 検知＋促し**: **抽出空**の検知 →「ログインが必要かもしれません」＋**SSO 非対応注記**＋ボタン提示（反応型入口・paywall URL 事前入力・retryUrl 設定保証）。**検証**: 閾値 unit＋実機。**✅ 2026-12-13 実装済み**（PR #25・`FailureMessages.suggestsLogin` unit test＋Eミュレで空ページ共有→促し表示→URL 事前入力確認）。
3. **③ cookie/UA 調整**: **defer**（該当サイトが出てから個別対応）。

### テスト方針
手動ログインは connectedAndroidTest で自動化できない。よって: (a) 純粋関数の unit test（URL 検証・閾値判定）、(b) **cookie fixture test**（`CookieManager` 経由で cookie を設定→`HeadlessWebViewLoader` がそれを送ることを検証＝核心の共有機構を手動ログインなしでテスト）、(c) 全フローは実機手動。

### 行わないこと（deferred）
- ログイン画面内の読み上げボタン（現ページ直接抽出）→ 後続
- login wall マーカー検知（サイト毎）→ 後続
- ログアウト／cookie 消去 UI → 後続
- SSO のみサービス対応 → **本方式では到達不可**（制約参照）

## アーキテクチャ

```
[他アプリ] --ACTION_SEND/ACTION_VIEW--> [ShareActivity]
                                            | URL検証 (http/https のみ)
                                            v
                                    [再生画面 (Compose)]
                                            |
                                            v
[ReadabilityService (foreground service, type=mediaPlayback)]
   |-- MediaSessionCompat --> [メディア通知: ヘッドライン/再生/一時/速度]
   |-- ArticleLoader (interface): ヘッドレスWebView (20s timeout, 抽出後destroy)
   |-- ReadabilityExtractor: Readability.js inject -> 本文テキスト (空=エラー)
   |     └─失敗時-> NanoFallbackExtractor: ML Kit GenAI (オンデバイス, ADR 0002)
   |-- TextToSpeechEngine: 文境界チャンク化・速度は永続化
```

- 言語: Kotlin + Jetpack Compose、compileSdk 35 / minSdk 26
- 依存: AndroidX 標準（Lifecycle, MediaSessionCompat — media3は使わない: TTS専用でExoPlayer不要）、Readability.js はassetsにvendor
- ページソース取得（ArticleLoader）はinterface化し、将来のログイン対応WebViewに差し替え可能に保つ

## マイルストーン

1. **M1 縦スライス**: Gradleプロジェクト作成 → 共有受け取り → 固定文字列の読み上げ → 通知。（E2Eで管道確認）
2. **M2 抽出**: ヘッドレスWebView＋Readability.js で実ページの本文抽出。**併せて実機（Pixel 9 Fold）での Gemini Nano 対応確認と抽出精度実測（ADR 0002 の検証ステップ）**
3. **M3 読み上げ本番**: TTS分割・速度調整・中断・MediaSession統合
4. **M4 失敗処理**: タイムアウト・抽出失敗・再試行・バックグラウンド失敗通知

## テスト方針

- 抽出ロジック: 代表的ページ（日本語ニュース、JSレンダリングサイト）のHTML fixtureでUnitテスト（JVM上のWebViewは動かないため、抽出結果の期待値は実測したfixtureで固定）
- URL検証・チャンク分割: 純粋関数としてUnitテスト
- 統合: エミュレータ（/dev/kvm あり、sdkmanagerで導入可）で実機相当の動作確認
- TTS・通知・Nanoフォールバック: 手動確認（エミュレータ。注意: エミュレータのTTS品質・日本語ボイスは実機と違う場合あり。Nano はエミュレータ非対応のため実機必須）
- 抽出検証（Readability.js）: **connectedAndroidTest（実機/Eミュレ）で実fixtureに対し検証**。JVM unit test は WebView/JS を実行できないため Readability 抽出には使えない（Eng review finding E1）。JVM unit test は純粋 Kotlin（UrlValidator, Chunker）のみ

## 制約・前提

- ターゲット device: **Pixel 9 Fold（本人所有機）**。Gemini Nano/AICore 対応機と想定されるが [estimated — M2で実機確認]
- 開発環境: JDK 21、Android SDK 35（~/android-sdk）、エミュレータ未導入だが導入可能
- 実機未接続（開発時点）。検証はエミュレータ＋fixtureベース、Nano 関連のみ実機必須

## 0I Temporal Interrogation（実装順の落とし穴）

```
  HOUR 1 (foundations):    Gradle scaffold、manifest の intent-filter/権限(POST_NOTIFICATIONS,
                           FOREGROUND_SERVICE_MEDIA_PLAYBACK, FOREGROUND_SERVICE)。SDK 35 ターゲット。
  HOUR 2-3 (core logic):   ACTION_SEND の extra は任意テキスト → URL検証ルール(scheme のみ受け入れ、
                           複数URLは最初のhttp/https URL)。Readability.js vendor には
                           Readability-ReadabilityView.js が同源なので単一ファイルで足りるか M2 で確認。
                           TTSチャンクの日本語文境界(。！？」)とmax文字数。
  HOUR 4-5 (integration):  サプライズ: FGS は Activity 起動直後でないと start 制約(Android 12+)。
                           通知チャンネルは全バージョン必須。WebView destroy 後 TTS は別スレッドで完走。
                           MediaSession の状態と画面状態の単一情報源を service に置く。
  HOUR 6+ (polish/tests):  エミュレータに日本語TTSボイスがあるか事前確認(無ければ実機orボイス追加)。
                           再試行時の二重セッション防止。
```

feasibility blocker なし。保留の設計選択: なし（すべて auto-decided 記録済み）。

<!-- AUTONOMOUS DECISION LOG -->

<!-- autoplan-accepted:ceo -->
- 速度調整の設定を永続化（SharedPreferences）。検証: 速度変更→アプリ再起動で復元（T5 manual）
- メディア通知にヘッドラインを表示。検証: 再生開始時に通知へヘッドラインが出る（T6 manual）
- URLとして検証できない共有テキストはエラー状態（サイレント丢弃なし）。検証: UrlValidator Unit test（scheme/長边界/unicode）（T2）
- Android 13+ で POST_NOTIFICATIONS ランタイム許可を要求、拒否時は再生継続・画面操作可能。検証: API35 Eミュレで許可/拒否両経路（T8）
- 抽出完了後WebViewをdestroy。検証: destroy log（T3）
- 抽出失敗・空結果時にオンデバイス Gemini Nano（ML Kit GenAI）で再抽出、非対応機は「フォールバック不可」を報告して従来エラー動作（ADR 0002）。検証: 実機(Pixel 9 Fold)で失敗 fixture が Nano で救済＋Readability との精度比較記録（T9）
- 履歴・スクロール同期・ログイン対応・エンジン選択UI は v1 外（TODOS.md）、クリップボード自動読み上げは却下（プライバシー）
<!-- /autoplan-accepted:ceo -->

<!-- autoplan-accepted:eng -->
- 抽出検証（Readability.js）は connectedAndroidTest（実機/Eミュレ）＋実fixture。JVM unit は純粋 Kotlin のみ（E1、決定 #11）。検証: T4/T10 の connectedAndroidTest green
- WebView destroy/初期化は main thread。T3 の検証に lifecycle 確認を含む（E2、決定 #12）
- ML Kit GenAI の artifact 座標・最小 API を T9 の surface-check で確認（E3、決定 #13）
- complexity gate: 元構成維持（縮小しない、決定 #10）。scope accepted as-is
- TODOS.md へ deferred 5件を auto-write 済み（履歴・スクロール同期・ログイン対応・エンジン選択・UI目視）
<!-- /autoplan-accepted:eng -->
## Review record

<!-- autoplan-phase-skips -->
- Phase 2 (Design): skipped — no UI scope detected（Phase 0 scope ツール、UI マッチ0件）
- Phase 2.5 (DX): skipped — no developer-facing surface（applicability gate: consumer Android アプリ。dxRequired は "SDK" 語の term マッチのみ。methodology 1-600/1878 行 read、gate 判断に必要十分）
<!-- /autoplan-phase-skips -->

<!-- autoplan-accepted:eng -->
- 抽出検証（Readability.js）は connectedAndroidTest（実機/Eミュレ）＋実fixture。JVM unit は純粋 Kotlin のみ（E1、決定 #11）。検証: T4/T10 の connectedAndroidTest green
- WebView destroy/初期化は main thread。T3 の検証に lifecycle 確認を含む（E2、決定 #12）
- ML Kit GenAI の artifact 座標・最小 API を T9 の surface-check で確認（E3、決定 #13）
- complexity gate: 元構成維持（縮小しない、決定 #10）。scope accepted as-is
- TODOS.md へ deferred 5件を auto-write 済み（履歴・スクロール同期・ログイン対応・エンジン選択・UI目視）
<!-- /autoplan-accepted:eng -->

## Eng Review (Phase 3)

### Scope Challenge

- Sub-problem mapping: 空リポジトリ。再利用可能な既存コードなし。OS API（TTS/WebView/MediaSessionCompat）と Readability.js/ML Kit GenAI のみ外部依存。
- Complexity check: 計画変更ファイル ~13、新規クラス/サービス 6+（ShareActivity, ArticleLoader, ReadabilityExtractor, NanoFallbackExtractor, TextToSpeechEngine, ReadabilityService, PlayerScreen 等）→ gate 発動。autoplan override（never reduce）＋ P5: 元構成維持（決定 #10）。pending remedies: なし。
- Search check: Search unavailable — proceeding with in-distribution knowledge only。
- TODOS cross-reference: TODOS.md 不存在→本レビューで auto-write（deferred 4件 + UI目視）。
- **Scope accepted as-is**。

### Findings

- `[INFORMATIONAL] (confidence: 8/10) PLAN.md テスト方針 — 「抽出ロジック: fixtureでUnitテスト」は JVM では成立しない。Robolectric は JS を実行せず、Readability.js は WebView 内でのみ動く`。修正: 抽出検証は connectedAndroidTest（実機/Eミュレ）＋実fixture。JVM unit は純粋 Kotlin のみ → 決定 #11、テスト方針に反映済み
- `[INFORMATIONAL] (confidence: 7/10) WebView API — destroy()/初期化は main thread 必須。サービス内 headless WebView は lifecycle 事故源` → 決定 #12、T3 検証に明記
- `[INFORMATIONAL] (confidence: 6/10) ML Kit GenAI の artifact 座標・最小 API level・デバイス対応は未確認 [estimated]` → 決定 #13、T9 の surface-check に組込み

### Section 1: Architecture

Design-twice: 第1の形（計画中）= service がパイプライン所有、extractor は fallback チェーン。第2の形（alternative, 5行スケッチ）= 単一の `ArticleExtractor` interface、Readability/Nano が実装、strategy 選択は service外。比較: 第1の形は抽出失敗の扱い（fallback顺序）を1箇所に隠蔽し public surface が小さい → **第1の形を採用**（deep module:  fewer calls per operation）。

Red flags 8項目: shallow module なし / information leakage なし（状態は service に単一所有）/ temporal decomposition なし / pass-through なし / split ownership なし / two ways なし / importable internals なし / hand-synced list なし。**Flags: 0**。

依存グラフは PLAN.md アーキテクチャ図を正とする（現行と整合、stale なし）。

### Section 2: Code Quality

用語は GLOSSARY.md 整合（本文/抽出/読み上げセッション）。命名は「何をするか」名乗せ。重複なし（greenfield）。interface 1本（ArticleLoader）は ADR 0001 の実需。Error handling は Section 2 registry（CEO phase）を正とし、catch-all は service 境界1箇所に限定。**No issues found**（E1-E3 はテスト/依存の finding として上記に記録済み）。

### Section 3: Test Review

Coverage diagram（plan stage、全 GAP は計画中のテストで埋まる前提）:

```
CODE PATHS                                          USER FLOWS
[+] ShareActivity/UrlValidator                      [+] 共有→読み上げ開始
  ├── [GAP→Unit] URL検証 happy/不正/長边界            ├── [GAP→E2E] 共有→再生→ロック継続
  └── [GAP→E2E] intent 2種                            └── [GAP→E2E] 連続共有2回（世代切替）
[+] ArticleLoader (WebView)                         [+] 失敗系
  ├── [GAP→E2E] load happy/timeout/4xx/ssl             ├── [GAP] 不正URL→エラー画面
  └── [GAP] destroy on main thread (E2)                ├── [GAP] 抽出失敗→Nano救済 or 報告
[+] ReadabilityExtractor/NanoFallback                └── [GAP] エンジン不在→報告
  ├── [GAP→E2E] 抽出 happy/empty/JS例外 (E1)
  └── [GAP→実機] Nano 救済＋精度比較 (T9)
[+] TextToSpeechEngine/Chunker
  ├── [GAP→Unit] チャンク分割（日本語境界/maxN）
  └── [GAP→E2E] 速度変更・永続化・中断

COVERAGE (plan): 0/N tested（greenfield）  | GAPS: 11（3 Unit, 5 E2E, 1 実機, 2 manual）
```

Test framework: 未検出（build file なし）。提案: JUnit4＋connectedAndroidTest（Android 標準、Layer 1）。新規 framework 導入なし。

Test Plan Artifact: `$GSTACK_STATE_ROOT/projects/ad-webtalk/knok-master-eng-review-test-plan-*.md` に書き出し済み（/qa 用）。

### Section 4: Performance

- DB/クエリなし。メモリ: WebView destroy で界限（決定 #6）。TTS チャンク maxN=4000字 [estimated] で queue 界限。遅い path: ページロード（20s上限）。N+1 なし。**No issues found**（maxN は 0I で記録済み、実装時に実測でよい）。

### Failure modes（eng 追加分）

```
CODEPATH                    | FAILURE MODE              | RESCUED? | TEST? | USER SEES?     | LOGGED?
----------------------------|---------------------------|----------|-------|----------------|-------
HeadlessWebViewLoader       | destroy thread violation  | Y(main)  | Y(T3)  | クラッシュせず | Y
ML Kit GenAI 初期化          | artifact/API 不在         | Y        | Y(T9)  | フォールバック不可報告 | Y
```

critical gaps: 0（既存 registry と合算）。

### Eng Reality rows

```
REALITY: premise-table pass 全前提はADR/GLOSSARY/会話に根拠、未検証2件はM2/T9検証明記済み unverified=2 PLAN.md:5
REALITY: already-done pass 空リポジトリ、originなし、コミット0（git log は no commits） PLAN.md:1
REALITY: surface-check finding ML Kit GenAI の artifact 座標・最小API未確認→T9に組込み（E3） PLAN.md:70
REALITY: binding-decisions pass 決定#1-#13がDecision Audit Trailに記録、decision-log記録済み PLAN.md:98
REALITY: numbers finding JDK21/SDK35=[measured: java -version, ls ~/android-sdk]、maxN4000字/20s=[estimated] PLAN.md:70
REALITY: deferred-asks pass TODOS.mdにdeferred 5件を自動記載済み PLAN.md:1
REALITY: pr-count pass ship-policy.json未作成、default 1 PR/wave PLAN.md:1
```

### Parallelization

Sequential implementation, no parallelization opportunity（単一モジュール、依存直列）。

### Eng Completion Summary

- Step 0: Scope Challenge — scope accepted as-is
- Reality rows: 下記
- Architecture Review: 0 issues（flags 0）
- Code Quality Review: 0 issues
- Test Review: diagram produced, 3 gaps identified（E1-E3、修正反映済み）
- Performance Review: 0 issues
- NOT in scope / What already exists: CEO phase 記載を正とする
- TODOS.md updates: 5 items auto-written
- Failure modes: 0 critical gaps
- Unresolved decisions: 0
- Outside voice: codex not_installed + subagent不可 → unavailable（single-reviewer mode）
- Parallelization: 1 lane, sequential
- Lake Score: N/A

<!-- autoplan-accepted:ceo -->
- 速度調整の設定を永続化（SharedPreferences）。検証: 速度変更→アプリ再起動で復元（T5 manual）
- メディア通知にヘッドラインを表示。検証: 再生開始時に通知へヘッドラインが出る（T6 manual）
- URLとして検証できない共有テキストはエラー状態（サイレント丢弃なし）。検証: UrlValidator Unit test（scheme/長边界/unicode）（T2）
- Android 13+ で POST_NOTIFICATIONS ランタイム許可を要求、拒否時は再生継続・画面操作可能。検証: API35 Eミュレで許可/拒否両経路（T8）
- 抽出完了後WebViewをdestroy。検証: destroy log（T3）
- 抽出失敗・空結果時にオンデバイス Gemini Nano（ML Kit GenAI）で再抽出、非対応機は「フォールバック不可」を報告して従来エラー動作（ADR 0002）。検証: 実機(Pixel 9 Fold)で失敗 fixture が Nano で救済＋Readability との精度比較記録（T9）
- 履歴・スクロール同期・ログイン対応・エンジン選択UI は v1 外（TODOS.md）、クリップボード自動読み上げは却下（プライバシー）
<!-- /autoplan-accepted:ceo -->

## Decision Audit Trail

| # | Phase | Decision | Classification | Principle | Rationale | Rejected |
|---|-------|----------|----------------|-----------|-----------|----------|
| 1 | ceo | review mode = SELECTIVE EXPANSION | mechanical | autoplan override | autoplan は mode を override 規定 | EXPANSION(過剰)/HOLD(机会見逃し) |
| 2 | ceo | 速度調整の永続化を v1 に追加 | taste | P2 boil lakes | 炸裂半径内・CC数分。毎回デフォルトに戻る摩擦は不要 | 毎回デフォルト (UX事故) |
| 3 | ceo | MediaSessionCompat (media3は不採用) | taste | P3 pragmatic | TTS専用。ExoPlayer/Player は不要な重量 | media3 (再生基盤がない) |
| 4 | ceo | POST_NOTIFICATIONS 要求フロー追加 | mechanical | P1 zero silent failures | API33+で通知不出=操作不能の silent failure | 放置 (制御不能) |
| 5 | ceo | 不正URL共有→エラー状態 | mechanical | P1 zero silent failures | text/plain はURLとは限らない | サイレント丢弃 |
| 6 | ceo | 抽出後のWebView destroy | mechanical | P5 explicit | WebView常駐はメモリ泥沼。抽出後は不要 | 常駐 (将来login対応時に再検討) |
| 7 | ceo | 履歴/スクロール/ログイン/エンジン選択を defer | mechanical | P3 pragmatic | 計画の明示的除外と整合。ログインはADR記載の差し替え口経由でv2 | v1に含める (scope creep) |
| 8 | ceo | クリップボード自動読み上げを skip | taste | P1 completeness(事故側) | 意図しない読み上げはprivacy事故。共有=明示的操作を維持 | 自動検出 |
| 9 | ceo | 抽出失敗時フォールバック＝オンデバイス Gemini Nano (ADR 0002) | taste | P1 completeness | ユーザー提案・承認済み。privacy 維持したまま最大の弱点（抽出失敗）を埋める | クラウドLLM（外部送信）、何もしない（弱点残留） |
| 10 | eng | complexity gate: 元構成維持（縮小しない） | taste | autoplan override (never reduce) + P5 | 責務が知識で分割済み（loader/extractor/tts/service）。統合は temporal decomposition 製造 | 小型構成（クラス統合） |
| 11 | eng | 抽出検証を connectedAndroidTest へ修正 (E1) | mechanical | P1 completeness | JVM unit test は JS/WebView を実行できず、計画の記述は成立しない | JVM fixture test のまま（空実行） |
| 12 | eng | WebView destroy は main thread + lifecycle 検証を T3 に明記 (E2) | mechanical | P5 explicit | WebView API のスレッド制約は実装時の事故源 | 暗黙任せ |
| 13 | eng | ML Kit GenAI の artifact 座標・最小APIを T9 の surface-check に組込み (E3) | mechanical | P1 | 依存の存在確認なしに計画は進まない | 後付け発見 |

## Review Sections (1-10)

### Section 1: Architecture Review

**Current scope**: Mode SELECTIVE EXPANSION（autoplan override）。 governing rows: #2(速度永続化, accepted), #3(MediaSessionCompat), #4(通知許可), #5(URL検証), #6(WebView destroy), #7(defer), #8(skip)。

```
[他アプリ] --intent--> [ShareActivity] --URL--> [ReadabilityService]
                                                  |
                     +----------------------------+-----------------------------+
                     v                            v                             v
              [ArticleLoader]            [ReadabilityExtractor]         [TextToSpeechEngine]
               WebView(一時)              JS inject->本文テキスト          チャンク->TTS
                     |                            |                             |
                     +-------------+--------------+                             |
                                   v                                            v
                            [状態管理 (service内)] <-------------------- [MediaSessionCompat]
                                   v                                            v
                            [再生画面 (Compose, 状態を購読)]              [メディア通知]
```

- **Data flow 4パス**: happy（URL→本文→音声）/ nil（extra がnull → 検証エラー）/ empty（本文空抽出 → エラー状態）/ error（load 失敗 → エラー＋再試行）。いずれも Section 2 registry で rescued。
- **State machine**: `Idle → Loading → Extracting → Ready → Speaking ⇄ Paused → Finished`、各段から `Failed`（再試行で Loading へ）。不正遷移（例: Loading→Speaking）は状態を service に集約することで遮断。
- **Coupling**: service が単一情報源。画面は購読のみ。正当（画面再起動で状態が消えない）。
- **Scaling**: 1同時セッションのみ（v1）。100x には履歴・キューが必要だが v1 外（TODOS）。
- **SPOF**: TTS エンジン（不在→エラー報告で対応済み）。WebView は都度生成で SPOF なし。
- **Security**: 外部入力はURLのみ。addJavascriptInterface は使わない（evaluateJavascript の戻り値のみ）。file:// 無効化、JS は抽出専用 WebView のみ有効。
- **Production failure**: ページ側の Readability.js への干渉（CSP等）は抽出失敗として resurface。
- **Rollback**: sideload アプリは uninstall = rollback。即時。

**Finding (High)**: 元計画に Android 13+ の POST_NOTIFICATIONS 不在 → 決定 #4 で修正済み（Apply 完了、本文反映済み）。
**Finding (Medium)**: 「MediaSessionCompat or media4」曖昧 → 決定 #3 で MediaSessionCompat に確定（本文反映済み）。

### Section 2: Error & Rescue Map

```
  METHOD/CODEPATH                    | WHAT CAN GO WRONG              | EXCEPTION CLASS
  -----------------------------------|--------------------------------|------------------
  ShareActivity#onCreate             | extra null / 不正テキスト        | InvalidUrlError
                                     | 20s 以内 render 完了せず         | TimeoutException
                                     | HTTP 4xx/5xx                    | HttpError
                                     | SSL エラー                      | SslError
                                     | Readability null / 本文空        | ExtractionEmptyError
                                     | TTS エンジン不在/日本語ボイス不在 | TtsUnavailableError
                                     | TTS synthesis 失敗               | TtsSynthError
                                     | オーディオフォーカス喪失          | AudioFocusLoss
                                     | 通知許可拒否(API33+)             | NotificationDenied
  -----------------------------------|--------------------------------|------------------

  EXCEPTION CLASS        | RESCUED? | RESCUE ACTION                      | USER SEES
  -----------------------|----------|------------------------------------|---------------------
  InvalidUrlError        | Y        | 検証で弾きエラー状態               | 「URLとして読めない内容です」
  TimeoutException       | Y        | エラー状態＋再試行ボタン           | 「読み込みがタイムアウト」
  HttpError              | Y        | エラー状態＋再試行（status表示）   | 「ページが開けない (404)」
  SslError               | Y        | エラー状態（再試行可、warn log）   | 「安全な接続で開けないページ」
  ExtractionEmptyError   | Y        | エラー状態＋再試行                 | 「本文を取得できませんでした」
  TtsUnavailableError    | Y        | 開始時チェック、通知＋画面エラー   | 「読み上げエンジンが未準備」
  NanoUnavailableError   | Y        | 非対応機検出、沈黙せず報告    | 「このdeviceでは補完抽出不可」
  TtsSynthError          | Y        | 1回再試行→該当チャンクスキップ＋log| 一節とばし（log に記録）
  AudioFocusLoss         | Y        | 一時停止（通知 States で同期）     | 自動ポーズ
  NotificationDenied     | Y        | 再生は継続、画面で全操作可能       | 通知なしで再生中
```

catch-all 禁止: `Exception` 捕mAは service 境界での「未分類エラー→失敗通知」1箇所に限定し、上記の Specific class を名前空間として残す。GAP: なし（元計画の GAP=不正URL・通知許可・TTS不在は全て registry 化済み）。

### Section 3: Security & Threat Model

- **Attack surface**: 任意URLのレンダリング。threat=悪意あるページが抽出JS環境を操作 → likelihood Low（addJavascriptInterface 不使用、bridge なし）、impact Low（結果はテキストのみTTSに流れる）。mitigation: bridge 無しの evaluateJavascript のみ、file:// 無効、WebView は抽出後 destroy（決定 #6）。
- **Input validation**: URL は scheme+host 必須、最大長2083文字、非URLは拒否（決定 #5）。
- **Secrets/PII**: なし（v1 は履歴なし・ログインなし）。ページ内容のログは出さない（error は種別のみ）。
- **Dependency risk**: Readability.js (Mozilla, MPL-2.0) — 実績あり。vendor 時はライセンスファイル同梱。
- **Injection**: TTS に流れるのは抽出テキストのみ。prompt injection 相当の脅別はなし（LLM呼び出しなし）。
- Findings: High 0、Medium 1（Readability.js の license 同梱を task に反映 — T4）。

### Section 4: Data Flow & Interaction Edge Cases

```
INPUT(shared text) -> VALIDATION(scheme/host) -> LOAD(WebView, 20s) -> EXTRACT(Readability)
   |nil/不正: エラー         |timeout/4xx/ssl: エラー        |null/empty: エラー        |JS例外: エラー
   -> TRANSFORM(チャンク化) -> PERSIST(速度のみ) -> OUTPUT(TTS)
   空本文: エラー   超長文: チャンクで界限   Unicode: そのまま
```

- **Async ordering**: 不変条件「同時に active な読み上げセッションは1つ」。境界=service の startSession()。競合ペア: (a) 新shared text着着時に旧ロード中 → 旧は破棄（generation counter で遮断）、(b) 速度変更とチャンク送出の交差 → setSpeechRate は次回 utterance から効く旧エンジン仕様を許容（チャンク境界で反映）。regression proof: generation counter の単体テスト（旧ロード完了時無視されること）。
- **Interaction edge cases**:

| INTERACTION | EDGE CASE | HANDLED? | HOW? |
|---|---|---|---|
| 共有2回連続 | 2つ目着着時に1つ目が再生中 | Y | 決定: 前セッション中断（計画）＋generation counter |
| 再試行連打 | 二重ロード | Y | Loading 中はボタン無効化 |
| 画面破棄→再表示 | service は存続 | Y | service が単一情報源 |
| ロック中失敗 | 通知1本 | Y | v1 計画どおり |
| ボイス未インストール | エンジン不在 | Y | 開始時チェック |

未処理 edge case: なし。

### Section 5: Code Quality Review

- 用語は GLOSSARY.md と整合（本文/抽出/読み上げセッションをクラス名と画面文言に反映）。
- 重複なし（greenfield）。命名: ArticleLoader/ReadabilityExtractor/TextToSpeechEngine は「何をするか」名乗せ。
- 過剰設計なし（interface 1本は ADR 0001 の将来ログイン対応という実需）。
- 複雑度: startSession の分岐（検証/ロード/抽出/TTS）は各 stage 関数に分割で 5 以下を維持。
- Finding: なし（Section 2 の GAP 修正が本セクションの apply 済み項目）。

### Section 6: Test Review

```
新設項目                     | TEST TYPE   | 存在 | happy / failure / edge
URL検証                      | Unit        | 計画 | ok / 不正テキスト・nil・2083字超 / unicode
チャンク分割(日本語文境界)    | Unit        | 計画 | ok / 記号なし長文 / 空文字
Readability抽出              | Unit(fixture)| 計画 | 実測HTML / 空本文 / nav混入
ArticleLoader (WebView)      | 統合(実機)   | 計画 | 実ページ / timeout 404 / JS必須サイト
TTS 読み上げ・通知・セッション中断 | 手動(Eミュレ) | 計画 | 再生 / エンジン不在 / 連続共有2回
```

- assertion check: URL検証は「scheme http/https のみ受理、他は InvalidUrlError」（wrong result: file:// や ftp を受理してしまうこと）、`no_claim=none beyond protects`。チャンクは「文境界で分割かつ maxN 字以内」（wrong: 1チャンクに全収、no_claim=TTS実合成は mock 外）。
- 2amテスト: 連続共有2回の generation counter 単体テスト。hostile QA: 2083字超・空 extra・10MB ページ。chaos: ロード中に画面回転。
- flakiness: fixture テストは実測 HTML を固定なので time/network 依存なし。Eミュレ依存のものは manual と明記済み。
- Finding: Medium 1 — fixture の「日本語ニュース実測」が M2 初動作になるため、fixture 取得手順を task に明記（T4）。

### Section 7: Performance Review

- WebView 内存: 都度生成・destroy で界限（決定 #6）。10MB ページでも extract 後解放。
- TTS チャンク: maxN（推奨4000字、エンジン制限の四半位）で queue 界限。
- 遅い path: ページロード（p99 ~20s 上限）、Readability inject（<1s 想定 [estimated]）。
- DB/キャッシュなし（v1）。Finding: なし。

### Section 8: Observability & Debuggability Review

- logcat 構造化ログ: session 開始/終了、load 結果種別、抽出文字数、チャンク数、失敗種別。PII（ページ内容・URL の全体）は log せず URL host と種別のみ。
- 3週間後のデバッグ: 失敗種別＋host＋文字数で再現行性判定可。crash 報告基盤（Sentry等）は v1 外 — 個人アプリなので logcat 依靠を正当化（Finding として記録、defer 扱い）。
- Finding: Medium 1 — 「失敗時の log 項目（種別/host/文字数）」を task に明記（T7）。

### Section 9: Deployment & Rollout Review

- sideload（debug/署名 release）のみ。store 出典なし → migration/feature flag 不要。
- Rollback: uninstall。環境 parity: Eミュレ（API35）＋実機未検証を risk として記録。
- post-deploy smoke: Eミュレで「共有→読み上げ開始」1本。
- Finding: Low 1 — 実機未検証（TTS エンジン差異）。v1 受入条件に明記（T8）。

### Section 10: Long-Term Trajectory Review

- 技術的借入: Readability.js vendor（更新は手動）、TTS エンジン依存（品質が OS 依存）。
- Path dependency: ArticleLoader interface で login 対応の口を確保済み（ADR 0001）。
- Reversibility: 4/5（アプリ全体は書き直しやすい。vendor 依存のみ弱ロックイン）。
- 1年の問い: GLOSSARY＋ADR＋本 plan で新規参入者が読める。
- Finding: なし。

### Section 11: Design & UX Review

SKIPPED (no UI scope) — Phase 0 scope ツールの判定（uiRequired=false、UI マッチ0件）に従いスキップ。ただし plan には再生画面が存在するため、実装後に目視確認を TODOS に記載（TODOS: UI 目視チェック）。

## NOT in scope（deferred/skipped、根拠つき）

- 履歴 — deferred（TODOS。v2 候補）
- スクロール同期 — deferred（TODOS。読み上げ体験の別段階）
- ログイン対応 — deferred（TODOS。ADR 0001 の差し替え口経由）
- エンジン選択UI — deferred（TODOS。Q2 決定）
- クリップボード自動読み上げ — skipped（privacy 事故、決定 #8）
- 多言語UI・オフラインボイス — skipped（対象外、grilling 決定）

## What already exists

- 空リポジトリ。再利用可能なコードなし。AndroidX・OS API（TTS/MediaSessionCompat/WebView）が土台。Readability.js のみ外部 vendor。

## Dream state delta

```
  CURRENT STATE                  THIS PLAN                  12-MONTH IDEAL
  URL共有は手動でブラウザ開く ---> [URL共有→耳で読む]管道v1 ---> [任意コンテンツの「聴く」基盤:
  だけの状態                      を確立                      履歴・ハイライト・login対応・
                                                             エンジン選択]
```

## Error & Rescue Registry

Section 2 の table を正とする（9 rows、0 GAP）。

## Failure Modes Registry

```
  CODEPATH              | FAILURE MODE          | RESCUED? | TEST? | USER SEES?        | LOGGED?
  ----------------------|-----------------------|----------|-------|-------------------|-------
  ShareActivity#onCreate| 不正URL共有           | Y        | Y( Unit)| エラー画面       | Y
  ArticleLoader#load    | タイムアウト/HTTP/SSL | Y        | Y( manual)| エラー＋再試行 | Y
  ReadabilityExtractor  | 本文空/JS例外         | Y        | Y(fixture)| エラー画面     | Y
  TextToSpeechEngine    | エンジン不在/synth失敗 | Y        | Y/manual| エラー/とばし   | Y
  ReadabilityService    | オーディオフォーカス喪失| Y        | Y/manual| 自動ポーズ      | Y
  ReadabilityService    | システムによるFGS kill| N        | N     |  silent          | N  <- 許容(v1)
  Notification          | 許可拒否(API33+)      | Y        | Y/manual| 通知なし再生    | N/A
```

CRITICAL GAP: 0（FGS kill は「 silent 」だが v1 の明示的許容: 再生継続の保証は OS 側、アプリ再起動しない。USER SEES=再生停止のみ）。

## Scope Expansion Decisions

- Accepted: 速度永続化(#2)、ヘッドライン通知具体化、不正URLエラー(#5)、通知許可(#4)、WebView destroy(#6)
- Deferred: 履歴、スクロール同期、ログイン対応、エンジン選択UI（TODOS.md 行き）
- Skipped: クリップボード自動読み上げ(#8)、多言語UI・オフラインボイス

## Diagrams produced

1. System architecture（Section 1）2. Data flow + shadow paths（Section 4）3. State machine（Section 1 本文）4. Error flow（Section 2 registry）。Deployment/Rollback: 単一 sideload のため図の価値なし（N/A と記録）。

### Stale Diagram Audit

- 既存図: PLAN.md アーキテクチャ図（更新済み、現行と整合）。他ファイルの図なし。stale: 0。

## Implementation Tasks
Synthesized from this review's findings. Each task derives from a specific finding above. Run with Claude Code or Codex; checkbox as you ship.

- [ ] **T1 (P1, human: ~4h / CC: ~20min)** — scaffold — Gradle プロジェクト＋manifest（intent-filter, 権限3種, minSdk26/compileSdk35）
  - Surfaced by: Section 1 — 権限不在 High finding（#4）
  - Files: settings.gradle.kts, app/build.gradle.kts, app/src/main/AndroidManifest.xml
  - Verify: `./gradlew assembleDebug` が通る
- [ ] **T2 (P1, human: ~3h / CC: ~15min)** — share — ShareActivity＋URL検証＋エラー状態
  - Surfaced by: Section 2 — InvalidUrlError GAP（#5）
  - Files: ShareActivity.kt, UrlValidator.kt + test
  - Verify: Unit test（scheme/http/長边界/unicode）＋ Eミュレで共有2種
- [ ] **T3 (P1, human: ~6h / CC: ~30min)** — loader — ArticleLoader（ヘッドレスWebView, 20s timeout, destroy, interface化）
  - Surfaced by: Section 1/4 — WebView destroy 決定（#6）、async ordering
  - Files: ArticleLoader.kt, HeadlessWebViewLoader.kt
  - Verify: Eミュレで実ページ取得＋kill 後 destroy log
- [ ] **T4 (P1, human: ~6h / CC: ~30min)** — extract — Readability.js vendor（license同梱）＋inject＋fixture Unitテスト
  - Surfaced by: Section 3/6 — license 同梱・fixture 取得手順 Medium findings
  - Files: assets/readability.js, ReadabilityExtractor.kt, fixtures/, test
  - Verify: 日本語ニュース fixture で本文抽出 test green（connectedAndroidTest、E1反映）
- [ ] **T5 (P1, human: ~5h / CC: ~25min)** — tts — TextToSpeechEngine（文境界チャンク・速度永続化・エンジン不在チェック）
  - Surfaced by: 決定 #2（速度永続化）、Section 2 — TtsUnavailable
  - Files: TextToSpeechEngine.kt, Chunker.kt + test, prefs
  - Verify: チャンク Unit test＋Eミュレで速度変更→再起動で永続
- [ ] **T6 (P2, human: ~6h / CC: ~30min)** — service — ReadabilityService（FGS type=mediaPlayback, MediaSessionCompat, 通知チャンネル, 連続共有 generation counter）
  - Surfaced by: Section 1/4 — 単一情報源・ordering
  - Files: ReadabilityService.kt, MediaControllerBridge.kt
  - Verify: ロックして再生継続、連続共有2回で旧セッション破棄（log）
- [ ] **T7 (P2, human: ~4h / CC: ~20min)** — failures — 失敗状態UI・再試行・BG失敗通知・log 項目（種別/host/文字数）
  - Surfaced by: Section 8 — log 項目 Medium finding
  - Files: PlayerScreen.kt, FailureNotifier.kt
  - Verify: 不正URL・404・抽出空の3系で画面＋通知
- [ ] **T8 (P2, human: ~2h / CC: ~10min)** — verify — POST_NOTIFICATIONS 要求フロー＋Eミュレ(API35)受入 smoke
  - Surfaced by: Section 9 — 実機未検証 risk
  - Files: NotificationPermission.kt, README 受入手順
  - Verify: API35 Eミュレで許可/拒否両経路
- [ ] **T9 (P2, human: ~6h / CC: ~30min)** — nano — ML Kit GenAI 依存追加＋NanoFallbackExtractor＋実機(Pixel 9 Fold)対応確認・精度実測
  - Surfaced by: 決定 #9 / ADR 0002
  - Files: NanoFallbackExtractor.kt, app/build.gradle.kts, fixtures/nano/
  - Verify: 実機で抽出失敗 fixture が Nano で救済されること＋Readability との精度比較記録
- [ ] **T10 (P1, human: ~3h / CC: ~15min)** — tests — 抽出検証を connectedAndroidTest に設定（実fixture、Eミュレ）
  - Surfaced by: Eng finding E1 — JVM unit test は JS/WebView を実行できない
  - Files: app/src/androidTest/, app/build.gradle.kts
  - Verify: ./gradlew connectedAndroidTest が fixture 抽出テストを実行

## TODOS.md updates（deferred 4件）

1. **読み上げセッション履歴** (P2, human: M/CC: S) — v2。文脈: v1 は URL ごとに独立セッション。再開則需要。
2. **再生位置と本文ハイライト同期** (P3, human: L/CC: M) — 読み上げ体験強化。文脈: TTS の utterance ID とチャンク対応から実装可。
3. **ログイン付きページ対応** (P2, human: L/CC: M) — 手動ログイン WebView。ADR 0001 の ArticleLoader 差し替え口を使う。
4. **音声エンジン選択UI** (P3, human: S/CC: S) — 多品質ボイス選定。Q2 決定（OS標準頼み）の拡張。
5. **UI 目視チェック（Eミュレ）** (P2, human: S/CC: S) — Section 11 スキップの補償。

## Completion Summary

```
  +====================================================================+
  |            MEGA PLAN REVIEW — COMPLETION SUMMARY                   |
  +====================================================================+
  | Mode selected        | SELECTIVE EXPANSION                       |
  | System Audit         | 空リポジトリ、design doc なし、learnings 0 |
  | Step 0               | SELECTION: SE + 決定 #1-#8         |
  | Section 1  (Arch)    | 2 issues found (permission, ambiguity)  |
  | Section 2  (Errors)  | 9 error paths mapped, 0 GAPS           |
  | Section 3  (Security)| 1 issue found, 0 High severity         |
  | Section 4  (Data/UX) | 7 edge cases mapped, 0 unhandled       |
  | Section 5  (Quality) | 0 issues found                          |
  | Section 6  (Tests)   | Diagram produced, 1 gap (fixture手順)   |
  | Section 7  (Perf)    | 0 issues found                          |
  | Section 8  (Observ)  | 1 gap found (log項目)                   |
  | Section 9  (Deploy)  | 1 risk flagged (実機未検証)             |
  | Section 10 (Future)  | Reversibility: 4/5, debt items: 2       |
  | Section 11 (Design)  | SKIPPED (no UI scope per scope tool)    |
  +--------------------------------------------------------------------+
  | NOT in scope         | written (6 items)                      |
  | What already exists  | written                                |
  | Dream state delta    | written                                |
  | Error/rescue registry| 9 rows, 0 CRITICAL GAPS                |
  | Failure modes        | 7 total, 0 CRITICAL GAPS               |
  | TODOS.md updates     | 5 items proposed                       |
  | Scope proposals      | 5 proposed, 3 accepted (SE)            |
  | CEO plan             | written (~/.gstack/.../ceo-plans/)     |
  | Outside voice        | codex not_installed + subagent不可      |
  | Lake Score           | N/A (coverage問答なし)                  |
  | Diagrams produced    | 4 (arch, dataflow, state, error)       |
  | Stale diagrams found | 0                                      |
  | Unresolved decisions | 0                                      |
  | Reality rows         | 7/7 rows, 2 unverified (README下)      |
  +====================================================================+
```

### Reality rows

```
REALITY: premise-table pass Chrome Reader Mode非公開はADRに記録、SDK在否は実測 unverified=2 docs/adr/0001-local-readability-extraction.md:3
REALITY: already-done pass 再利用可能な既存コードなし（empty repo、origin なし、コミット0） PLAN.md:1
REALITY: surface-check pass sdkmanager/adb/gradle実在確認済み（ls実測） PLAN.md:70
REALITY: binding-decisions pass decision-search 0件、grilling決定はGLOSSARY/ADRに記録済み GLOSSARY.md:1
REALITY: numbers finding JDK21/SDK35=[measured: java -version, ls ~/android-sdk]、20s timeoutと4000字=[estimated] PLAN.md:70
REALITY: deferred-asks pass linked issue なし（Pass） PLAN.md:1
REALITY: pr-count pass ship-policy.json 未作成、default 1 PR/wave で運用 PLAN.md:1
```

unverified=2（Readability.js 日本語精度、TTS エンジン品質 — いずれも M2/M3 で実測予定、task T4/T5 に検証ステップ明記済み）

## GSTACK REVIEW REPORT

| Review | Trigger | Why | Runs | Status | Findings |
|--------|---------|-----|------|--------|----------|
| CEO Review | `/plan-ceo-review` via /autoplan | Scope & strategy | 1 | clear | 5 proposals, 3 accepted, 4 deferred |
| Outside Review | codex (not_installed) | Independent 2nd opinion | 0 | unavailable | no completed external review |
| Eng Review | `/plan-eng-review` via /autoplan | Architecture & tests (required) | 1 | clear | 3 issues, 0 critical gaps |
| Design Review | `/plan-design-review` | UI/UX gaps | 0 | skipped (no UI scope) | — |
| DX Review | `/plan-devex-review` via /autoplan | Developer experience gaps | 0 | skipped (no developer-facing surface) | — |

- **OUTSIDE COVERAGE:** codex not_installed（全フェーズ）; native subagent dispatch 不可（本ホストに Agent ツールなし）→ 全フェーズ single-reviewer mode。外部レビュー未完了。
- **VERDICT:** CEO + ENG CLEARED — ready to implement

NO UNRESOLVED DECISIONS