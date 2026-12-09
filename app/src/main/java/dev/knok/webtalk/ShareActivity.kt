package dev.knok.webtalk

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.TextView

/**
 * 共有エントリポイント: 他アプリから共有された URL（ACTION_SEND / ACTION_VIEW）を受け取り検証する。
 *
 * 有効な URL は [ReadabilityService]（読み上げフォアグラウンドサービス）へ引き継ぐ。
 * 無効な URL はエラー状態を表示し、黙って破棄しない（Q11）。
 */
class ShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val raw = sharedText(intent)
        when (val result = UrlValidator.validate(raw ?: "")) {
            is UrlValidation.Valid -> {
                // M1 縦スライス: 検証済み URL を読み上げサービスへ引き継ぐ。
                // ShareActivity は表示中なので startForegroundService は Android 12+ でも許可される
                // （framework API、minSdk 26 で充足）。
                startForegroundService(
                    Intent(this, ReadabilityService::class.java).apply {
                        putExtra(ReadabilityService.EXTRA_URL, result.url)
                    },
                )
                finish()
            }
            is UrlValidation.Invalid -> showError(result.reason)
        }
    }

    /** ACTION_SEND は EXTRA_TEXT、ACTION_VIEW は data 文字列から取得する。 */
    private fun sharedText(intent: Intent): String? =
        if (intent.action == Intent.ACTION_SEND) {
            intent.getStringExtra(Intent.EXTRA_TEXT)
        } else {
            intent.dataString
        }

    private fun showError(reason: InvalidUrlReason) {
        val message = when (reason) {
            InvalidUrlReason.EMPTY -> "共有されたテキストが空です。URL を共有してください。"
            InvalidUrlReason.NOT_HTTP -> "http/https の URL として認識できませんでした。"
            InvalidUrlReason.TOO_LONG ->
                "URL が長すぎます（上限 ${UrlValidator.MAX_URL_LENGTH} 文字）。"
            InvalidUrlReason.MALFORMED -> "URL として解析できませんでした。"
        }
        val view = TextView(this).apply {
            text = message
            setPadding(48, 48, 48, 48)
        }
        setContentView(view)
    }
}
