# ログイン付きページ対応はアプリ内 WebView＋共有 cookie

ログイン付き（ペイウォール／ログイン wall）ページは v1 のヘッドレス読み込みでは**本文**を抽出できず、読み上げが失敗する。ユーザーが手動でログイン操作する可視の**ログイン画面**（任意の URL を開ける）を追加し、ログイン状態（cookie/localStorage）をアプリの**共有 cookie ストア**（既定 CookieManager・プロセス全体・永続）に書く。既存のヘッドレスローダー（HeadlessWebViewLoader）も同じストアを参照するため、**一度ログインすれば既存の抽出パイプラインが該当サイトで自動成功**する — 抽出側（ArticleLoader → ReadabilityExtractor）は無変更。

## Considered Options

- **アプリ内 WebView＋共有 CookieManager（採用）**: 抽出パイプラインは無変更・全部ローカルでプライバシー整合・コード最小。
- Chrome Custom Tabs: Chrome のプロファイルでログイン済みページを開ける（SSO も動作）が、アプリは Custom Tab から**本文を抽出できない**（fire-and-forget）→ TTS に渡せない。却下。
- Chrome の cookie DB を WebView に共有: Chrome の cookie はプライベート／サンドボックスで公開 API なし・プライバシー方針（全部ローカル）に反する。却下。
- ログイン WebView から直接抽出（ヘッドレス再読込なし）: 可能だが新 service 入口が必要で WebView と TTS パイプラインが結合する。後続に延期（今回はログイン後 MainActivity の「再試行」を使う）。

## Consequences

- **SSO（Google/Facebook/Apple）ログインは動かない**: プロバイダが WebView 内 OAuth を block（`disallowed_useragent`）し、手動操作でも回避不可。本方式が対応するのは**メール＋パスワード（or トークン）**方式のサービスのみ。SSO のみサービスは TTS 到達不可。
- ADR 0001 の「ページソース取得（ArticleLoader）を差し替え可能に保つ」foresight は**行使しなかった**: ArticleLoader を差し替えず、cookie で橋渡しした（ヘッドレスローダーは無変更）。
- 一部の paywall iframe はサードパーティ cookie を要求 → ログイン画面で enable。User-Agent はサイト毎調整が必要になる場合あり。
- cookie/localStorage はアプリ内サンドボックス内に留まる（プライバシー整合）。ログは host のみ（既存方針）。