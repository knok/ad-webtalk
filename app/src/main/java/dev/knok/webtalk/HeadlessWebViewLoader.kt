package dev.knok.webtalk

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * ヘッドレス WebView ローダー（ADR 0001 / Q6）。
 *
 * ページ完了（onPageFinished）後、リソース要求等非アクティビティが [SETTLE_MS] 続いたら
 * 読み込み完了とみなす（network-idle の近似）。全体は [TIMEOUT_MS] で打ち切る。
 * WebView の作成/破棄は常に main thread（決定 #12）。
 */
class HeadlessWebViewLoader(private val context: Context) : ArticleLoader {

    override suspend fun load(url: String): LoadResult = withContext(Dispatchers.Main) {
        val webView = createWebView()
        val handler = Handler(Looper.getMainLooper())
        var lastActivity = SystemClock.uptimeMillis()
        var pageFinished = false
        var finalUrl: String? = null

        suspendCancellableCoroutine { cont ->
            // 予約済みコールバック。finish() で一括除去し、失敗時のポーリングリークを防ぐ
            val callbacks = mutableListOf<Runnable>()
            var destroyed = false

            fun destroyOnce() {
                if (destroyed) return
                destroyed = true
                destroyWebView(webView)
            }

            fun finish(result: LoadResult) {
                callbacks.forEach(handler::removeCallbacks)
                if (!cont.isActive) return
                if (result is LoadResult.Failure) destroyOnce()
                cont.resume(result)
            }

            val settleCheck = object : Runnable {
                override fun run() {
                    if (pageFinished &&
                        SystemClock.uptimeMillis() - lastActivity >= SETTLE_MS
                    ) {
                        val loadedUrl = finalUrl
                        if (loadedUrl != null) {
                            // WebView 内蔵エラーページの検出: 読み込み失敗時にエラーページ DOM が
                            // 文書としてコミットされる異常ケース（ERR_CACHE_MISS 等）があり、
                            // 検出しないとエラーページの文面が本文として読み上げられる。
                            probeErrorPage(webView) { isError ->
                                if (isError) {
                                    finish(LoadResult.Failure(LoadFailureReason.IO_ERROR))
                                } else {
                                    finish(LoadResult.Success(LoadedArticle(webView, loadedUrl)))
                                }
                            }
                        } else {
                            finish(LoadResult.Failure(LoadFailureReason.IO_ERROR))
                        }
                        return
                    }
                    handler.postDelayed(this, POLL_MS)
                }
            }

            val timeout = Runnable {
                finish(LoadResult.Failure(LoadFailureReason.TIMEOUT))
            }

            callbacks += settleCheck
            callbacks += timeout

            cont.invokeOnCancellation {
                // キャンセルスレッドは main 以外になり得るため、破棄は main thread へ post する
                handler.post {
                    handler.removeCallbacks(timeout)
                    handler.removeCallbacks(settleCheck)
                    destroyOnce()
                }
            }

            webView.webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                    lastActivity = SystemClock.uptimeMillis()
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    pageFinished = true
                    finalUrl = url
                    lastActivity = SystemClock.uptimeMillis()
                }

                override fun shouldInterceptRequest(
                    view: WebView,
                    request: WebResourceRequest,
                ): WebResourceResponse? {
                    // サブリソース（画像/XHR 等）の要求もアクティビティとして数える
                    lastActivity = SystemClock.uptimeMillis()
                    return super.shouldInterceptRequest(view, request)
                }

                override fun onReceivedError(
                    view: WebView,
                    request: WebResourceRequest,
                    error: WebResourceError,
                ) {
                    // メインフレームのネットワーク層エラー（接続拒否/DNS 等）は IO_ERROR。
                    // サーバの 4xx/5xx は onReceivedHttpError 側で HTTP_ERROR として扱う。
                    if (request.isForMainFrame) {
                        // ERR_CACHE_MISS は誤発火（実読込は継続する）な場合と、読み込みが
                        // 失敗してエラーページがコミットされる異常ケースがある。後者は
                        // settle 時の probeErrorPage が IO_ERROR に落とすため、ここでは無視する。
                        if (error.description == "net::ERR_CACHE_MISS") return
                        // プライバシー方針: URL 全文ではなく host のみログする
                        Log.w(TAG, "load error: code=${error.errorCode} desc=${error.description} host=${UrlValidator.hostOf(request.url.toString())}")
                        finish(LoadResult.Failure(LoadFailureReason.IO_ERROR))
                    }
                }

                override fun onReceivedHttpError(
                    view: WebView,
                    request: WebResourceRequest,
                    errorResponse: WebResourceResponse,
                ) {
                    // WebView 内蔵エラーページの検出は settle 時（probeErrorPage）で行う。
                    if (request.isForMainFrame) {
                        // ステータスコードは失敗通知の文言用（「ページが開けません（404）」）
                        finish(
                            LoadResult.Failure(
                                LoadFailureReason.HTTP_ERROR,
                                errorResponse.statusCode,
                            ),
                        )
                    }
                }
            }

            handler.post(settleCheck)
            handler.postDelayed(timeout, TIMEOUT_MS)
            try {
                webView.loadUrl(url)
            } catch (e: IllegalArgumentException) {
                Log.w(TAG, "loadUrl rejected: host=${UrlValidator.hostOf(url)}", e)
                finish(LoadResult.Failure(LoadFailureReason.IO_ERROR))
            }
        }
    }

    override fun destroy(page: LoadedArticle) {
        destroyWebView(page.webView)
    }

    private fun createWebView(): WebView = WebView(context.applicationContext).apply {
        settings.javaScriptEnabled = true // T4 の Readability.js に必要
        settings.domStorageEnabled = true
        settings.safeBrowsingEnabled = true
    }

    /**
     * 文書が WebView 内蔵エラーページかを判定する（非同期・main thread）。
     *
     * マーカーはロケール非依存: 「Upside down Android」HTML コメントと、エラー画像の
     * base64 先頭（PNG IHDR・50x26）。WebView の内蔵ページ構造に依存するため、
     * OS/WebView 更新で無効化する可能性あり（TODOS 参照）。
     */
    private fun probeErrorPage(webView: WebView, onResult: (Boolean) -> Unit) {
        val script =
            "var h=document.documentElement?document.documentElement.outerHTML:'';" +
                "(h.indexOf('Upside down Android')>=0" +
                "||h.indexOf('iVBORw0KGgoAAAANSUhEUgAAADIAAAAa')>=0)"
        // WebView 破棄後はコールバックが呼ばれないことがあるため、呼べない場合は
        // タイムアウト（TIMEOUT）のセーフティネットが拾う。
        webView.evaluateJavascript(script) { result ->
            onResult(result?.contains("true") == true)
        }
    }

    private fun destroyWebView(webView: WebView) {
        // WebView 破棄は main thread 必須（決定 #12）
        check(Looper.myLooper() == Looper.getMainLooper()) {
            "WebView destroy must run on the main thread"
        }
        webView.destroy()
        Log.d(TAG, "WebView destroyed")
    }

    companion object {
        private const val TAG = "WebtalkLoader"

        /** 全体タイムアウト（Q6: 20秒）。 */
        private const val TIMEOUT_MS = 20_000L

        /** 非アクティビティとみなす静止時間[estimated]（実機調整は TODOS）。 */
        private const val SETTLE_MS = 1_500L

        /** 静止判定のポーリング間隔。 */
        private const val POLL_MS = 250L
    }
}
