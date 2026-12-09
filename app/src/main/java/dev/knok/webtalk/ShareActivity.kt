package dev.knok.webtalk

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.widget.TextView

/**
 * 共有エントリポイント: 他アプリから共有された URL（ACTION_SEND / ACTION_VIEW）を受け取り検証する。
 *
 * 有効な URL は T6/T7 で読み上げサービス＋プレイヤー画面へ引き継ぐ（現在はログ＋finish のみ）。
 * 無効な URL はエラー状態を表示し、黙って破棄しない（Q11）。
 */
class ShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val raw = sharedText(intent)
        when (val result = UrlValidator.validate(raw ?: "")) {
            is UrlValidation.Valid -> {
                // T6/T7: ReadabilityService 起動とプレイヤー画面表示に差し替え予定。
                // プライバシー方針（全部ローカル）に合わせ、URL 全文ではなく host のみログする
                // （クエリの追跡トークン等を logcat に残さない）。
                Log.i(TAG, "URL accepted: ${result.host}")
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

    companion object {
        private const val TAG = "WebtalkShare"
    }
}
