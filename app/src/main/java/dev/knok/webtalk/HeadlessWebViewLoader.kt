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
                            finish(LoadResult.Success(LoadedArticle(webView, loadedUrl)))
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
                        // ERR_CACHE_MISS は WebView の既知の誤発火（実読込は継続する）。
                        // 無視しても実際に失敗するなら network-idle 判定側が TIMEOUT に落ちる。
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
                    if (request.isForMainFrame) {
                        finish(LoadResult.Failure(LoadFailureReason.HTTP_ERROR))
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
