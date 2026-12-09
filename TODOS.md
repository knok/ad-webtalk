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
- **Pros**: 声音の質をユーザーが選べる / **Cons**: エンジン差異のテスト面拡大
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
