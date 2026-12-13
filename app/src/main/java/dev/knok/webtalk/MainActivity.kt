package dev.knok.webtalk

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import android.view.View
import android.widget.Button
import android.widget.TextView

/**
 * 読み上げ再生画面（T7）。[ReadabilityService] に bind して状態を観測・制御する。
 *
 * 表示（PR B1）: ヘッドラインと状態（読み込み中/再生中/一時停止/失敗）。
 * コントロール（PR B2）: 再生/一時停止、速度 0.75x〜2x、失敗時の再試行。
 * BG 再生は通知（メディア通知＋失敗通知）経由でも操作でき、通知タップでこの画面を開く。
 *
 * bind は [android.content.Context.BIND_AUTO_CREATE]: セッションが動いていなくても service を
 * 生成し IDLE 状態を表示する。audio focus はセッション開始時（[MediaControllerBridge.showLoading]）
 * にのみ取得するため、bind だけでは他音声を邪魔しない。
 *
 * 再試行（FAILED 時のみ）: [PlayerState.retryUrl] を用いて [ReadabilityService] を再起動する。
 * 画面がフォアグラウンドのため startForegroundService は Android 12+ でも許可される
 * （ShareActivity の開始経路と同じ）。
 */
class MainActivity : Activity() {

    private lateinit var headlineView: TextView
    private lateinit var stateView: TextView
    private lateinit var playPauseButton: Button
    private lateinit var speedButton: Button
    private lateinit var retryButton: Button
    private lateinit var loginPromptView: TextView
    private lateinit var loginPromptButton: Button

    private var controller: PlayerController? = null
    private var connection: ServiceConnection? = null

    /** 直近の状態（再試行 URL・現速度の保持用。service が単一情報源、ここは表示キャッシュ）。 */
    private var lastState: PlayerState? = null

    /** service からの状態変化。UI スレッドで呼ばれる想定だが [runOnUiThread] で保険をかける。 */
    private val listener = PlayerStateListener { state -> render(state) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        headlineView = findViewById(R.id.headline)
        stateView = findViewById(R.id.state)
        playPauseButton = findViewById(R.id.playPause)
        speedButton = findViewById(R.id.speed)
        retryButton = findViewById(R.id.retry)
        loginPromptView = findViewById(R.id.loginPrompt)
        loginPromptButton = findViewById(R.id.loginPromptButton)

        playPauseButton.setOnClickListener { togglePlayPause() }
        speedButton.setOnClickListener { cycleSpeed() }
        retryButton.setOnClickListener { retry() }

        // 反応型入口（PR② / ADR-0003）: 失敗ページの URL を事前入力してログイン画面を開く
        loginPromptButton.setOnClickListener { openLoginWithRetryUrl() }

        // 常設入口（PR① / ADR-0003）: ログイン画面を開く（前受けログイン）
        findViewById<Button>(R.id.login).setOnClickListener {
            startActivity(Intent(this, LoginWebViewActivity::class.java))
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
        }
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

    /** 再試行: 失敗した URL で service を再起動する（FAILED 時のみ retryUrl を持つ）。 */
    private fun retry() {
        val url = lastState?.retryUrl ?: return
        startForegroundService(
            Intent(this, ReadabilityService::class.java).apply {
                putExtra(ReadabilityService.EXTRA_URL, url)
            },
        )
    }

    /** 反応型入口（PR②）: 失敗ページの URL を事前入力してログイン画面を開く。
     *  ログイン後は「再試行」で cookie 付きヘッドレス再読込→成功（PLAN ログイン後トリガー）。 */
    private fun openLoginWithRetryUrl() {
        val url = lastState?.retryUrl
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
        const val IDLE_HINT = "他アプリから URL を共有すると、本文を読み上げます。"
        const val DEFAULT_SPEED = 1.0f

        /** 速度の段階（CEO #7: 0.75x〜2x）。tap で循環切り替え。 */
        val SPEEDS = floatArrayOf(0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)
    }
}