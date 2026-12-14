# Webtalk

[![F-Droid](https://img.shields.io/f-droid/v/dev.knok.webtalk)](https://f-droid.org/packages/dev.knok.webtalk/)
[![License: Apache-2.0](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](LICENSE)

他アプリから共有された URL の**本文だけ**を音声読み上げする Android アプリ（TTS）。
ヘッドレス WebView ＋ Readability.js で本文を抽出し、オンデバイスの TTS で読み上げる。
すべてローカルで完結する（外部 LLM へは送信しない）。プライバシー重視: 履歴なし・
ログインなし・ログは URL 全文ではなく host のみ。

- 表示名: Webtalk / パッケージ: `dev.knok.webtalk`
- minSdk 26 / targetSdk 35 / ターゲット機: Pixel 9 Fold

## ビルドとテスト

```sh
./gradlew :app:assembleDebug              # ビルド
./gradlew :app:testDebugUnitTest          # JVM unit test（純粋 Kotlin のみ）
./gradlew :app:connectedDebugAndroidTest  # connected test（エミュレータ/実機が必要）
./gradlew :app:installDebug               # インストール
```

## 受入手順（T8: POST_NOTIFICATIONS、Android 13+）

再生通知・失敗通知は Android 13（API 33）で実行時許可が必要。エミュレータ（API35）で
許可/拒否の両経路を検証する。共有エントリポイント（`ShareActivity`）で URL を受け取ると、
未許可のときのみ許可ダイアログが表示され、**拒否しても読み上げは継続する**。
（ダイアログのボタン名はロケール依存: 日本語ロケールで「許可」/「拒否」、
英語ロケールで Allow / Don't allow。）

### 許可経路

```sh
adb shell pm revoke dev.knok.webtalk android.permission.POST_NOTIFICATIONS
# URL を共有 → 許可ダイアログ → 「許可」（en ロケール: Allow）
adb shell dumpsys notification --noredact | grep webtalk   # 再生通知が出ることを確認
```

### 拒否経路

```sh
adb shell pm revoke dev.knok.webtalk android.permission.POST_NOTIFICATIONS
# URL を共有 → ダイアログ → 「拒否」（en ロケール: Don't allow）
adb logcat -s WebtalkService   # 「セッション開始」があり例外なし（＝再生継続、通知なし）
```

### 許可済み経路（回帰）

```sh
# 許可済みのまま URL を共有 → ダイアログが出ず、読み上げ＋通知が即時開始
adb shell pm grant dev.knok.webtalk android.permission.POST_NOTIFICATIONS
```

共有の送信例:

```sh
adb shell am start -a android.intent.action.SEND -t text/plain \
  --es android.intent.extra.TEXT "https://example.com/article" \
  dev.knok.webtalk/.ShareActivity
```