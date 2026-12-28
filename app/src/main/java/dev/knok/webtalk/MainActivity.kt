package dev.knok.webtalk

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.http.SslError
import android.os.Bundle
import android.os.IBinder
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.SeekBar
import android.widget.TextView

/**
 * 読み上げ再生画面（T7）。[ReadabilityService] に bind して状態を観測・制御する。
 *
 * 表示（PR B1）: ヘッドラインと状態（読み込み中/再生中/一時停止/失敗）。
 * コントロール（PR B2）: 再生/一時停止、速度 0.75x〜2x、失敗時の再試行。
 * BG 再生は通知（メディア通知＋失敗通知）経由でも操作でき、通知タップでこの画面を開く。
 *
 * URL 直接入力: 常時表示の入力欄＋「読む」ボタン（IME「Go」も同義・D20）で
 * [ReadabilityService] を直接起動する（ShareActivity 経由にしない・Q2）。
 * 再生中の読み上げ元 URL（[PlayerState.sourceUrl]）も入力欄へ反映する
 * （Q9: hasFocus ガード＋null/空スキップ・D17）。
 *
 * 埋め込み WebView（grilling 2026-12 要望③④ / ADR-0005）: 下 2/3 に可視 WebView。
 * sourceUrl 変化時のみ load（default CookieManager 共有・ヘッドレスと二重 load）。
 * ナビ（戻る/進む/再読み込み）＋「このページを読む」で currentUrl を**新セッション**として
 * 読み上げる（ページネーション対応・Q8=a）。
 *
 * bind は [android.content.Context.BIND_AUTO_CREATE]: セッションが動いていなくても service を
 * 生成し IDLE 状態を表示する。audio focus はセッション開始時（[MediaControllerBridge.showLoading]）
 * にのみ取得するため、bind だけでは他音声を邪魔しない。
 *
 * 再試行（FAILED 時のみ）: [PlayerState.sourceUrl] を用いて [ReadabilityService] を再起動する。
 * 画面がフォアグラウンドのため startForegroundService は Android 12+ でも許可される
 * （ShareActivity の開始経路と同じ）。
 */
class MainActivity : Activity() {

    private lateinit var headlineView: TextView
    private lateinit var stateView: TextView
    private lateinit var urlInputView: EditText
    private lateinit var playButton: Button
    private lateinit var seekBar: SeekBar
    private lateinit var playPauseButton: Button
    private lateinit var speedButton: Button
    private lateinit var retryButton: Button
    private lateinit var loginPromptView: TextView
    private lateinit var loginPromptButton: Button

    private var controller: PlayerController? = null
    private var connection: ServiceConnection? = null

    /** 埋め込み WebView（ADR-0005）とナビ。 */
    private lateinit var embeddedWebView: WebView
    private lateinit var backButton: Button
    private lateinit var forwardButton: Button
    private lateinit var reloadButton: Button
    private lateinit var readPageButton: Button

    /** 埋め込み WebView に load 済みの URL（再 load 抑止用・Q13）。 */
    private var lastLoadedUrl: String? = null

    /** 許可結果待ちの検証済み URL（同一インスタンス内のみ。ShareActivity と同型・D19）。 */
    private var pendingPlayUrl: String? = null

    /** slider をドラッグ中か（render の progress 上書き抑止・ADR-0004）。 */
    private var seeking = false

    /** 直近の状態（読み上げ元 URL・現速度の保持用。service が単一情報源、ここは表示キャッシュ）。 */
    private var lastState: PlayerState? = null

    /** service からの状態変化。UI スレッドで呼ばれる想定だが [runOnUiThread] で保険をかける。 */
    private val listener = PlayerStateListener { state -> render(state) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        headlineView = findViewById(R.id.headline)
        stateView = findViewById(R.id.state)
        urlInputView = findViewById(R.id.urlInput)
        playButton = findViewById(R.id.playButton)
        seekBar = findViewById(R.id.seekBar)
        playPauseButton = findViewById(R.id.playPause)
        speedButton = findViewById(R.id.speed)
        retryButton = findViewById(R.id.retry)
        loginPromptView = findViewById(R.id.loginPrompt)
        loginPromptButton = findViewById(R.id.loginPromptButton)

        // URL 直接入力: 「読む」と IME「Go」が同ハンドラ（D20）
        playButton.setOnClickListener { playUrl() }
        urlInputView.setOnEditorActionListener { _, actionId, event ->
            val isGo = actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE
            // AOSP IME は ENTER の DOWN/UP 両方で editor action を dispatch する（実機観測）。
            // null event（純 IME dispatch 系）または ACTION_DOWN だけが発火対象。
            val firstDispatch = event == null || event.action == KeyEvent.ACTION_DOWN
            if (isGo && firstDispatch) {
                playUrl()
                true
            } else {
                false
            }
        }

        playPauseButton.setOnClickListener { togglePlayPause() }
        speedButton.setOnClickListener { cycleSpeed() }
        retryButton.setOnClickListener { retry() }

        // slider seek（ADR-0004）: ドラッグ終了で service へ転送
        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {}
            override fun onStartTrackingTouch(bar: SeekBar) {
                seeking = true
            }

            override fun onStopTrackingTouch(bar: SeekBar) {
                seeking = false
                controller?.seek(bar.progress)
            }
        })

        // 反応型入口（PR② / ADR-0003）: 失敗ページの URL を事前入力してログイン画面を開く
        loginPromptButton.setOnClickListener { openLoginWithRetryUrl() }

        // 常設入口（PR① / ADR-0003）: ログイン画面を開く（前受けログイン）
        findViewById<Button>(R.id.login).setOnClickListener {
            startActivity(Intent(this, LoginWebViewActivity::class.java))
        }

        // 埋め込み WebView＋ナビ（ADR-0005）
        embeddedWebView = findViewById(R.id.embeddedWebView)
        backButton = findViewById(R.id.backButton)
        forwardButton = findViewById(R.id.forwardButton)
        reloadButton = findViewById(R.id.reloadButton)
        readPageButton = findViewById(R.id.readPageButton)
        embeddedWebView.settings.javaScriptEnabled = true
        embeddedWebView.settings.domStorageEnabled = true
        embeddedWebView.settings.safeBrowsingEnabled = true

        // セキュリティ強化: file:// / content:// へのアクセスを無効化（API 26-29 はデフォルト許可）
        @Suppress("DEPRECATION") // API 30+ は非推奨だが 26-29 の既定上書きに必要
        embeddedWebView.settings.allowFileAccess = false

        @Suppress("DEPRECATION")
        embeddedWebView.settings.allowContentAccess = false
        CookieManager.getInstance().setAcceptThirdPartyCookies(embeddedWebView, true)
        embeddedWebView.webViewClient = object : WebViewClient() {
            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                updateNavButtons()
            }

            override fun onReceivedSslError(
                view: WebView,
                handler: SslErrorHandler,
                error: SslError,
            ) {
                // SSL エラーを黙って通過させない（LoginWebViewActivity と同じ姿勢）
                handler.cancel()
                Log.w(TAG, "SSL error cancelled: host=${UrlValidator.hostOf(error.url)}")
            }
        }
        backButton.setOnClickListener { embeddedWebView.goBack() }
        forwardButton.setOnClickListener { embeddedWebView.goForward() }
        reloadButton.setOnClickListener { embeddedWebView.reload() }

        // 「このページを読む」: WebView の currentUrl を新セッションとして読み上げ（Q8=a）。
        // UrlValidator 経由（playUrl と同型）: about:blank 等の非 http 生 URL が service へ
        // 渡るのを防ぐ（新規起動直後の押下 — PR #34 レビュー P2）。
        readPageButton.setOnClickListener {
            val url = embeddedWebView.url
            if (url == null) return@setOnClickListener
            when (val result = UrlValidator.validate(url)) {
                is UrlValidation.Valid -> beginSession(result.url)
                is UrlValidation.Invalid -> stateView.setText(invalidUrlMessage(result.reason))
            }
        }

        // bind 完了までの間も空画面に見せない（IDLE のヒントを初期表示）
        stateView.setText(IDLE_HINT)
    }

    override fun onStart() {
        super.onStart()
        bindPlayer()
    }

    override fun onStop() {
        super.onStop()
        unbindPlayer()
    }

    override fun onPause() {
        super.onPause()
        // 埋め込み WebView の JS/timer/アニメーションを停止（PR #34 レビュー P2）。
        // cookie は pause/destroy 時 flush（LoginWebViewActivity と同型）。
        embeddedWebView.onPause()
        CookieManager.getInstance().flush()
    }

    override fun onResume() {
        super.onResume()
        embeddedWebView.onResume()
    }

    override fun onDestroy() {
        CookieManager.getInstance().flush()
        // リーク防止: 親から外して destroy（WebView は activity context＋描画ページを
        // 保持する — 回転ごとのリーク防衛。saveState/restoreState は省略: 回転後は
        // render 路が sourceUrl を再 load するため restore 直後に上書きされる）。
        (embeddedWebView.parent as? ViewGroup)?.removeView(embeddedWebView)
        embeddedWebView.destroy()
        super.onDestroy()
    }

    private fun bindPlayer() {
        if (connection != null) return // 二重 bind 防止
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                val c = service as? PlayerController
                controller = c
                c?.addListener(listener) // 登録時に現状態が即同期される
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                controller?.removeListener(listener)
                controller = null
            }
        }
        connection = conn
        bindService(Intent(this, ReadabilityService::class.java), conn, Context.BIND_AUTO_CREATE)
    }

    private fun unbindPlayer() {
        controller?.removeListener(listener)
        controller = null
        connection?.let { unbindService(it) }
        connection = null
    }

    private fun render(state: PlayerState) {
        runOnUiThread {
            lastState = state
            val headline = state.headline
            headlineView.text = headline ?: ""
            headlineView.visibility = if (headline.isNullOrEmpty()) View.GONE else View.VISIBLE
            stateView.setText(stateText(state))

            val playing = state.uiState == PlayerUiState.PLAYING
            val paused = state.uiState == PlayerUiState.PAUSED
            val active = playing || paused
            playPauseButton.visibility = if (active) View.VISIBLE else View.GONE
            playPauseButton.setText(if (playing) "一時停止" else "再生")
            speedButton.visibility = if (active) View.VISIBLE else View.GONE
            speedButton.setText("速度 ${state.speed}x")
            retryButton.visibility =
                if (state.uiState == PlayerUiState.FAILED) View.VISIBLE else View.GONE
            // ログイン促し（PR②）: FAILED かつ抽出空のときだけ（文言＋SSO 注記＋反応型入口）
            val prompt = state.uiState == PlayerUiState.FAILED && state.suggestLogin
            loginPromptView.visibility = if (prompt) View.VISIBLE else View.GONE
            loginPromptButton.visibility = if (prompt) View.VISIBLE else View.GONE

            // 読み上げ元 URL を入力欄へ反映（Q9/Q11）: null/空はスキップして再 bind 即時同期での
            // 入力 wipe を防ぎ、hasFocus ガードで編集中の上書きも防ぐ（D17: ガードだけでは
            // フォーカス外取り逃がし）。「読む」押下後も入力欄はそのまま残す（Q10）。
            val source = state.sourceUrl
            if (!source.isNullOrEmpty() && !urlInputView.hasFocus()) {
                urlInputView.setText(source)
            }

            // slider（ADR-0004）: totalChunks > 0 のときだけ表示・progress は position。
            // ドラッグ中は render の上書き抑止（onStopTrackingTouch で seek する）。
            val total = state.totalChunks
            seekBar.visibility = if (total > 0) View.VISIBLE else View.GONE
            seekBar.max = (total - 1).coerceAtLeast(0)
            if (!seeking) {
                seekBar.progress = state.position.coerceIn(0, seekBar.max)
            }

            // 埋め込み WebView（Q5/Q13）: sourceUrl 変化時のみ load（再 bind 即時同期含む
            // 再 load を防ぐ）。cookie は default CookieManager 共有（ADR-0003 経路）。
            if (!source.isNullOrEmpty() && source != lastLoadedUrl) {
                lastLoadedUrl = source
                embeddedWebView.loadUrl(source)
            }
        }
    }

    /** ナビ行の enable 切替（戻る/進む・LoginWebViewActivity と同じ）。 */
    private fun updateNavButtons() {
        backButton.isEnabled = embeddedWebView.canGoBack()
        forwardButton.isEnabled = embeddedWebView.canGoForward()
    }

    /** 「読む」/ IME「Go」（Q2/Q3/Q13/Q14）: 入力欄の URL を検証して service を起動する。
     *  不正時は [stateView] にエラーメッセージ（D16: ShareActivity のフル画面差し替えは
     *  再生画面に合わない。service 状態は変わらないので、次の状態変化まで表示が残る・
     *  厳格モード＝サイレント丢弃なし）。 */
    private fun playUrl() {
        when (val result = UrlValidator.validate(urlInputView.text.toString())) {
            is UrlValidation.Valid -> beginSession(result.url)
            is UrlValidation.Invalid -> stateView.setText(invalidUrlMessage(result.reason))
        }
    }

    /** 許可の準備ができていれば開始、必要なら一度だけ要求して結果を待つ（ShareActivity と同型・D19）。
     *  逐次順は service の通知投稿時点での許可状態を確定させるため。拒否でも再生は継続
     *  （registry: NotificationDenied）。 */
    private fun beginSession(url: String) {
        if (!NotificationPermission.shouldRequest(this)) {
            startSession(url)
            return
        }
        pendingPlayUrl = url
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
        val url = pendingPlayUrl
        pendingPlayUrl = null
        // 許可・拒否かかわらず開始する（registry: 拒否でも再生継続）
        if (url != null) startSession(url)
    }

    /** 検証済み URL を読み上げサービスへ引き継ぐ（[retry] / ShareActivity と同じ経路・Q13）。
     *  画面がフォアグラウンドのため startForegroundService は Android 12+ でも許可される。 */
    private fun startSession(url: String) {
        startForegroundService(
            Intent(this, ReadabilityService::class.java).apply {
                putExtra(ReadabilityService.EXTRA_URL, url)
            },
        )
    }

    /** 不正 URL の stateView 文言（ShareActivity の showError と同内容・入力欄脈絡の EMPTY のみ異なる）。 */
    private fun invalidUrlMessage(reason: InvalidUrlReason): String = when (reason) {
        InvalidUrlReason.EMPTY -> "URL を入力してください。"
        InvalidUrlReason.NOT_HTTP -> "http/https の URL として認識できませんでした。"
        InvalidUrlReason.TOO_LONG ->
            "URL が長すぎます（上限 ${UrlValidator.MAX_URL_LENGTH} 文字）。"
        InvalidUrlReason.MALFORMED -> "URL として解析できませんでした。"
    }

    /** 再生/一時停止のトグル。現状態に応じて service へ転送する。 */
    private fun togglePlayPause() {
        val c = controller ?: return
        if (lastState?.uiState == PlayerUiState.PLAYING) c.pause() else c.play()
    }

    /** 速度を次の段階へ切り替える（0.75x〜2x を循環）。 */
    private fun cycleSpeed() {
        val c = controller ?: return
        c.setSpeed(nextSpeed(lastState?.speed ?: DEFAULT_SPEED))
    }

    /** 再試行: 失敗した URL で service を再起動する（FAILED 時のみ sourceUrl を持つ）。 */
    private fun retry() {
        val url = lastState?.sourceUrl ?: return
        startForegroundService(
            Intent(this, ReadabilityService::class.java).apply {
                putExtra(ReadabilityService.EXTRA_URL, url)
            },
        )
    }

    /** 反応型入口（PR②）: 失敗ページの URL を事前入力してログイン画面を開く。
     *  ログイン後は「再試行」で cookie 付きヘッドレス再読込→成功（PLAN ログイン後トリガー）。 */
    private fun openLoginWithRetryUrl() {
        val url = lastState?.sourceUrl
        val intent = Intent(this, LoginWebViewActivity::class.java)
        if (url != null) intent.putExtra(LoginWebViewActivity.EXTRA_URL, url)
        startActivity(intent)
    }

    private fun stateText(state: PlayerState): String = when (state.uiState) {
        PlayerUiState.IDLE -> IDLE_HINT
        PlayerUiState.LOADING -> "読み込み中…"
        PlayerUiState.PLAYING -> "再生中"
        PlayerUiState.PAUSED -> "一時停止中"
        PlayerUiState.FAILED -> state.errorMessage ?: "読み上げに失敗しました"
    }

    /** 現速度の次の段階。リスト外（想定外の値）なら先頭からやり直す。 */
    private fun nextSpeed(current: Float): Float {
        for (i in SPEEDS.indices) {
            if (SPEEDS[i] == current) return SPEEDS[(i + 1) % SPEEDS.size]
        }
        return SPEEDS[0]
    }

    private companion object {
        const val TAG = "WebtalkMain"
        const val IDLE_HINT = "URL を入力するか、他アプリから共有すると、本文を読み上げます。"
        const val DEFAULT_SPEED = 1.0f

        /** 速度の段階（CEO #7: 0.75x〜2x）。tap で循環切り替え。 */
        val SPEEDS = floatArrayOf(0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)
    }
}