# 埋め込み WebView＋次ページ再生は 1/3:2/3 分割のプレイヤー画面に

読み上げ再生画面（MainActivity）の**下 2/3** に可視の**埋め込み WebView** を置き、sourceUrl を表示・操作する。ナビ（戻る/進む/再読み込み）＋「このページを読む」で WebView の currentUrl を**新セッション**として読み上げ、**ページネーション**（複数ページに分割された記事）に対応する。比率 1/3:2/3 は後で調整想定。

## Considered Options

- **1/3:2/3 上下分割＋ヘッドレス二重 load 維持（採用）**: 上＝既存プレイヤー UI（スクロール可）、下＝ナビ行＋WebView。sourceUrl 変化時のみ load（default CookieManager 共有・ADR-0003 経路）。ヘッドレスは BG 継続用の抽出源として残す。trade-off: **同一 URL の二重 load**（ネットワーク 2 回）だが、単一情報源（service の抽出結果）を崩さない。
- 可視 WebView を抽出源に切り替え（MainActivity 表示中のみ）: BG 経路と分岐が生まれ、service に「どの WebView から抽出したか」の状態が要る。二重 load の浪费と引き換えに分岐成本が高い。却下。
- ボトムシート / draggable divider: 比率調整は後で XML 1 行（weight）で変えられるため、instumentation 不要。却下（YAGNI）。

## 次ページは新セッション（Q8=a）

「このページを読む」押下は **currentUrl で `startSession`**（前セッション中断）。GLOSSARY「読み上げセッション」=「指定された1本のURLに紐づく読み上げの単位・前のセッションを中断して開始」と**既存定義のまま整合**（URL が変われば新セッション）。同一セッションのチャンク差し替え（継続型）は模型変更を要するため不採用。

## Consequences

- **明示ボタン**（Q6=a）: 自動再生（doOnPageFinished）は広告・ログイン遷移でも発火するため不採用。ユーザーが「このページを読む」押下時のみ。
- WebView 設定は LoginWebViewActivity と同型（javaScript/domStorage/safeBrowsing・file/content 無効化・サードパーティ cookie・SSL cancel）。
- ナビは `canGoBack()/canGoForward()` で enable 切替（doUpdateVisitedHistory）。
- 可視 WebView のナビゲーションは**読み上げ位置に影響しない**（読み上げはヘッドレス抽出のチャンク列）。次ページを聴くのは明示操作のみ。
- 「このページを読む」は currentUrl == sourceUrl のときでも新セッション（＝最初から読み直し）になる。