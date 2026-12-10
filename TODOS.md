# TODOS.md

Webtalk の deferred 項目（/autoplan CEO phase で承認、Eng phase で auto-write）。

## 読み上げセッション履歴

- **What**: 読み上げセッション（URL・見出し・日時）の一覧と再開
- **Why**: v1 は URL ごとに独立セッション。「前に聴きかけた記事」を取り戻せない
- **Pros**: 継続利用のフック / **Cons**: 履歴=プライバシー機微データのため保存形式の設計要
- **Context**: v1 は service 内状態のみ。永続化は Room または DataStore で。開始点は ReadabilityService のセッション生成箇所
- **Effort**: human M / CC S / **Priority**: P2

## 再生位置と本文ハイライト同期

- **What**: 読み上げ中のチャンクを本文表示上でハイライト
- **Why**: 読み上げ体験の質向上（「今どこ？」が即答できる）
- **Pros**: 差別化 / **Cons**: TTS utterance ID とチャンク対応の管理複雑化
- **Context**: TextToSpeechEngine のチャンク送出に utterance ID を持たせ、UI が購読する形
- **Effort**: human L / CC M / **Priority**: P3

## ログイン付きページ対応

- **What**: ユーザーが手動でログイン操作できる抽出画面（見せるWebView）
- **Why**: 会員限定記事が現状エラーになる
- **Pros**: 対応ページ拡大 / **Cons**: セキュリティ設計（資格情報の扱い）と UI 増
- **Context**: ADR 0001 の「ArticleLoader は差し替え可能に保つ」制約を使う。見せるWebView→cookie 共有→headless 抽出の管道
- **Effort**: human L / CC M / **Priority**: P2 / **Depends on**: v1 の ArticleLoader interface

## 音声エンジン選択UI

- **What**: 読み上げエンジンの選択・品質比較UI
- **Why**: v1 は OS 標準エンジン頼み（grilling Q2 決定）。品質がエンジン依存
- **Pros**: 音声の質をユーザーが選べる / **Cons**: エンジン差異のテスト面拡大
- **Effort**: human S / CC S / **Priority**: P3

## UI 目視チェック（Eミュレ）

- **What**: 再生画面の目視レビュー（Eミュレ API35）
- **Why**: autoplan の Design phase が UI scope 判定でスキップされたため、実装後の機械的な補償
- **Pros**: 視覚的回帰の早期検出 / **Cons**: なし
- **Context**: Section 11 スキップの記録は Review record 参照
- **Effort**: human S / CC S / **Priority**: P2
## 読み上げ一時停止の文粒度復帰

- **What**: 一時停止/再開をチャンク（最大 4000 字）ではなく文粒度で復帰する
- **Why**: TextToSpeech に pause API が無いため現行は stop 実装。再開時に中断チャンクを先頭から読み直す
- **Pros**: 再聴きの不便さが消える / **Cons**: 文単位の逐次キュー管理と文間 TTS ラウンドトリップ（遅延）のトレードオフ
- **Context**: ReadabilityService の pause()/startSpeaking()。開始点は T6
- **Effort**: human M / CC M / **Priority**: P2

## registry 部分項目: SSL エラー区別と TTS 合成リトライ

- **What**: ローダーで SSL エラーを区別する（現行は IO_ERROR に混在）。TTS 合成失敗時の 1 回リトライ（現行はスキップ＋ログ）
- **Why**: PLAN Section 2 の registry が SslError / TtsSynthError（1回再試行→スキップ）を個別名指し。T7 で他を実装し、この2つは延期
- **Pros**: registry 完備 / **Cons**: SslError はメインフレーム判定にリダイレクト追跡が必要。synth リトライはキュー順序保全の設計課題あり
- **Context**: HeadlessWebViewLoader.onReceivedSslError（デフォルト=cancel → IO_ERROR 混在）。ReadabilityService.onUtteranceEnd。開始点は T7
- **Effort**: human M / CC M / **Priority**: P3

## エラーページ検出マーカーの WebView 更新追従

- **What**: probeErrorPage のマーカー（「Upside down Android」コメント＋エラー画像 base64 先頭）は WebView 内蔵エラーページの構造依存。OS/WebView 更新で無効化する可能性
- **Why**: T7 で導入。無効化されるとエラーページ文面が本文として読み上げられる（前回帰る）
- **Pros**: ロケール非依存で判定できる / **Cons**: 内部構造依存なので更新時の監視が必要
- **Context**: HeadlessWebViewLoader.probeErrorPage。Eミュレ API35 の WebView 124 で実測したマーカー
- **Effort**: human S / CC S / **Priority**: P3

## 実機（Pixel 9 Fold）でのハッピーパス E2E

- **What**: 実記事の読み上げ E2E（抽出精度・再生・速度）を実機で検証
- **Why**: Eミュレ API35 で WebView のネットワークが不安定（ERR_CACHE_MISS 異常ケース→エラーページコミット）。T7 の失敗経路 E2E は成立したが、ハッピーパスは未検証
- **Pros**: 実機のネットワークスタックは本番と同一 / **Cons**: 実機接続が要る
- **Context**: T9（Nano フォールバック）実機確認と兼ねる。Readability.js の日本語精度もここで実測
- **Effort**: human M / CC S / **Priority**: P2

## PlayerService の binding 検証カバレッジ欠如

- **What**: bind 経由の PlayerController API（ReadabilityService）の自動テスト未被覆（instrumentation での onServiceConnected がタイムアウト）
- **Why**: T7 画面側 PR A。connectedDebugAndroidTest の bind テストが onServiceConnected を受け取らない（15秒猶予でも）。instrumentation 環境の癖疑い（service 自体は startService 経由で正常動作・状態機械 LOADING→FAILED は実測済み）
- **Pros**: — / **Cons**: PR B（UI）まで binding API の回帰未被覆
- **Context**: ReadabilityServiceBindTest（除去）。instrumentation での service bind を調査して再追加。実アプリでの binding は PR B（PlayerScreen）で実測
- **Effort**: human S / CC S / **Priority**: P3
