# 抽出失敗時のフォールバック: オンデバイス Gemini Nano（ML Kit GenAI）

Readability.js による**本文**抽出が失敗・空結果のとき、オンデバイスの Gemini Nano（ML Kit GenAI API、text-only prompt）へフォールバックする。プライバシー（全部ローカル）という既存決定を維持したまま、「抽出失敗」という最大の弱点だけを埋めるため。クラウド LLM API は却下（ページ内容の外部送信とAPIキー管理が ADR 0001 のプライバシー観点と衝突）。

## Status

**延期**（2026-12-11・T9 surface-check）: 想定していた依存「ML Kit GenAI」の公開 artifact が存在しないことを確認した（Google Maven・Maven Central ともに未掲載）。Gemini Nano にアクセスする公開 SDK（AICore ラッパー）も現時点で存在しない。そのため v1 では本 ADR の実装を見送り、抽出失敗時は現状どおりエラー状態＋再試行を提示する。再検討の契機: (1) ML Kit GenAI の一般公開、(2) AICore 公開 SDK の登場、(3) MediaPipe による Gemini Nano ラッパーの提供。MediaPipe tasks-genai（0.10.35）は存在するが Gemma の .task モデル（数 GB）を動かす別物であり、v1 のサイズ感には向かない。

## Considered Options

- **Readability メイン＋Gemini Nano フォールバック（採用）**: 無料・ローカル・非対応機では従来動作にフォールバック。
- クラウド LLM API をメイン化: 品質は最もロバストだが外部送信＋キー管理。
- 何もしない（Readability のみ）: 抽出失敗が v1 の最大の体験弱点のまま残る。

## Consequences

- Gemini Nano 非対応デバイスではフォールバック不可 → 従来どおりエラー状態＋再試行。沈黙のフォールバックにしないこと。
- 小型モデル（~3.25B）の文脈制限ため、長い記事はチャンク分割プロンプトが必要 [estimated — 実測前要]。
- M2 で「デバイスの Nano 対応確認＋抽出精度実測」が必須（Readability との比較.fixture 使用）。