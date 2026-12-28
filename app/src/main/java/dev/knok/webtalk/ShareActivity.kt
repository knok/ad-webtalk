package dev.knok.webtalk

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.TextView

/**
 * 共有エントリポイント: 他アプリから共有された URL（ACTION_SEND / ACTION_VIEW）を受け取り検証する。
 *
 * 有効な URL は [ReadabilityService]（読み上げフォアグラウンドサービス）へ引き継ぎ、
 * プレイヤー画面（[MainActivity]）へ着地する（grilling Q3: 共有後も Webtalk が
 * アクティブなまま。抽出失敗多く、その場で「再試行」できる）。
 * 無効な URL はエラー状態を表示し、黙って破棄しない（Q11）。
 */
class ShareActivity : Activity() {

    /** 許可結果待ちの検証済み URL（同一インスタンス内のみ。recreate は intent 再配送で自己修復）。 */
    private var pendingUrl: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val raw = sharedText(intent)
        when (val result = UrlValidator.validate(raw ?: "")) {
            is UrlValidation.Valid -> beginSession(result.url)
            is UrlValidation.Invalid -> showError(result.reason)
        }
    }

    /**
     * 許可の準備ができていれば読み上げ開始、必要なら一度だけ要求して結果を待つ（T8）。
     *
     * 要求→結果→service 起動の逐次順だが、これは service が通知を投稿する時点での
     * 許可状態を確定させるため（並行だと許可取得前に通知投稿を試み、取得しても
     * 取りこぼす）。拒否でも再生は継続する（registry: NotificationDenied）。
     */
    private fun beginSession(url: String) {
        if (!NotificationPermission.shouldRequest(this)) {
            startService(url)
            return
        }
        pendingUrl = url
        requestPermissions(
            arrayOf(Manifest.permission.POST_NOTIFICATIONS),
            NotificationPermission.REQUEST_CODE,
        )
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != NotificationPermission.REQUEST_CODE) return
        val url = pendingUrl
        pendingUrl = null
        // 許可・拒否かかわらず開始する（registry: 拒否でも再生継続・画面操作可能）
        if (url != null) startService(url)
    }

    /** 検証済み URL を読み上げサービスへ引き継いでプレイヤー画面へ着地する（Q3）。
     *  ShareActivity は表示中なので startForegroundService は Android 12+ でも許可される
     *  （framework API、minSdk 26 で充足）。
     *  着地後は ShareActivity を finish するため、戻るときの 1 つ前は共有元アプリ。 */
    private fun startService(url: String) {
        startForegroundService(
            Intent(this, ReadabilityService::class.java).apply {
                putExtra(ReadabilityService.EXTRA_URL, url)
            },
        )
        startActivity(Intent(this, MainActivity::class.java))
        finish()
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
