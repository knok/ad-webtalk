# 本文抽出はローカルのReadability.js（ヘッドレスWebView）で行う

Chromeのリーディングモードは外部アプリからアクセス不可（APIもintentも非公開、WebViewにも存在しない）だったため、同等品質の抽出を自前で行う。Mozilla公開のReadability.jsをアプリ内ヘッドレスWebViewで動かす方式を、共有されたURLの**本文**抽出に使う。

## Considered Options

- **ヘッドレスWebView + Readability.js（採用）**: JSレンダリング済みDOMをそのまま抽出色きでき、全部ローカルで完結。コード量も最小。
- 外部サービス（Jina Reader等）へのURL送信: 精度は高いがプライバシーと外部依存が出る。
- HTML取得して丸ごとテキスト化: JS必須サイトが読めず、ナビ・広告混入で品質が低い。

## Consequences

- 未来の読者は「なぜChromeのReader Mode APIでなく自前抽出か」と思うかもしれない: ChromeにそのAPIが存在しないため。
- 将来、ログイン付きページ対応（ユーザーが手動でログイン操作できる抽出画面）を追加する場合、抽出パイプラインの「ページソース取得」部分を差し替え可能な形に保つ。