package dev.knok.webtalk

import android.app.Activity
import android.net.http.SslError
import android.os.Bundle
import android.util.Log
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.Toast

/**
 * ログイン画面（PR① / ADR-0003）: ユーザーが手動ログインする可視の WebView。
 *
 * 任意の URL を開ける（前受けログイン）。ログイン後の cookie/localStorage はアプリの
 * 共有 cookie ストア（既定 CookieManager・プロセス全体・永続）に書かれる。既存の
 * ヘッドレスローダー（[HeadlessWebViewLoader]）も同じストアを参照するため、一度ログイン
 * すれば既存の「共有→読込→抽出→読み上げ」が該当サイトで自動成功する（抽出側無変更）。
 *
 * 🔴 SSO（Google/Facebook/Apple）ログインは動かない: プロバイダが WebView 内 OAuth を
 * block（`disallowed_useragent`）し、手動操作でも回避不可。メール＋パスワード（or トークン）
 * 方式のサービスのみ対応。
 *
 * セキュリティ強化（ヘッドレスより攻撃面の大きいミニブラウザになるため）:
 * file:// / content:// 無効、SSL エラーは通過させない（[onReceivedSslError] が cancel）、
 * ログは host のみ。cookie は画面 pause/destroy 時に [CookieManager.flush] で永続化する
 * （アプリは『ログイン完了』を検知できないため『ログイン後』では flush できない）。
 */
class LoginWebViewActivity : Activity() {

    private lateinit var urlInput: EditText
    private lateinit var openButton: Button
    private lateinit var backButton: Button
    private lateinit var forwardButton: Button
    private lateinit var webView: WebView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_login_webview)
        urlInput = findViewById(R.id.urlInput)
        openButton = findViewById(R.id.openButton)
        backButton = findViewById(R.id.backButton)
        forwardButton = findViewById(R.id.forwardButton)
        webView = findViewById(R.id.webView)

        configureWebView()

        openButton.setOnClickListener { openUrl() }
        urlInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                openUrl()
                true
            } else {
                false
            }
        }
        backButton.setOnClickListener { if (webView.canGoBack()) webView.goBack() }
        forwardButton.setOnClickListener { if (webView.canGoForward()) webView.goForward() }

        // 初期 URL: 反応型入口（[EXTRA_URL]・PR② で使用）または状態復元（回転/プロセス死）
        val initial = intent.getStringExtra(EXTRA_URL) ?: savedInstanceState?.getString(KEY_URL)
        if (initial != null) {
            val valid = UrlValidator.validate(initial)
            if (valid is UrlValidation.Valid) {
                urlInput.setText(valid.url)
                webView.loadUrl(valid.url)
            }
        }
    }

    private fun configureWebView() {
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.safeBrowsingEnabled = true
        // セキュリティ強化: file:// / content:// へのアクセスを無効化（API 26-29 はデフォルト許可）
        @Suppress("DEPRECATION") // API 30+ は非推奨だが 26-29 の既定上書きに必要
        webView.settings.allowFileAccess = false
        webView.settings.allowContentAccess = false
        // ログインフローでサードパーティ cookie を有効化（一部の paywall iframe が要求）
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)
        webView.webViewClient = object : WebViewClient() {
            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                if (url != null) urlInput.setText(url)
                updateNavButtons()
            }

            override fun onReceivedSslError(
                view: WebView,
                handler: SslErrorHandler,
                error: SslError,
            ) {
                // SSL エラーを黙って通過させない（セキュリティ強化）
                handler.cancel()
                // プライバシー方針: URL 全文ではなく host のみログする
                Log.w(TAG, "SSL error cancelled: host=${UrlValidator.hostOf(error.url)}")
            }
        }
    }

    private fun openUrl() {
        val input = urlInput.text.toString()
        when (val v = UrlValidator.validate(input)) {
            is UrlValidation.Valid -> {
                webView.loadUrl(v.url)
                urlInput.clearFocus()
            }
            is UrlValidation.Invalid ->
                Toast.makeText(this, "URL として読めない内容です", Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateNavButtons() {
        backButton.isEnabled = webView.canGoBack()
        forwardButton.isEnabled = webView.canGoForward()
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
    }

    override fun onPause() {
        super.onPause()
        webView.onPause()
        // 画面離脱時に cookie を永続化（アプリは『ログイン完了』を検知できない）
        CookieManager.getInstance().flush()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_URL, webView.url)
    }

    override fun onDestroy() {
        CookieManager.getInstance().flush()
        webView.apply {
            (parent as? ViewGroup)?.removeView(this)
            destroy()
        }
        super.onDestroy()
    }

    companion object {
        /** 反応型入口（PR②）が事前入力する URL。 */
        const val EXTRA_URL = "dev.knok.webtalk.extra_url"
        private const val KEY_URL = "url"
        private const val TAG = "WebtalkLogin"
    }
}