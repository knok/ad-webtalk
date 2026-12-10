package dev.knok.webtalk

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import android.view.View
import android.widget.TextView

/**
 * 読み上げ再生画面（T7）。[ReadabilityService] に bind して状態を観測・表示する。
 *
 * PR B1（表示層）: ヘッドラインと状態（読み込み中/再生中/一時停止/失敗）を出すのみ。
 * コントロール（再生/一時停止/速度/再試行）は PR B2。BG 再生は通知（メディア通知＋失敗通知）
 * 経由でも操作でき、通知タップでこの画面を開く（contentIntent は T6/T7 で既存）。
 *
 * bind は [android.content.Context.BIND_AUTO_CREATE]: セッションが動いていなくても service を
 * 生成し IDLE 状態を表示する。audio focus はセッション開始時（[MediaControllerBridge.showLoading]）
 * にのみ取得するため、bind だけでは他音声を邪魔しない。
 */
class MainActivity : Activity() {

    private lateinit var headlineView: TextView
    private lateinit var stateView: TextView

    private var controller: PlayerController? = null
    private var connection: ServiceConnection? = null

    /** service からの状態変化。UI スレッドで呼ばれる想定だが [runOnUiThread] で保険をかける。 */
    private val listener = PlayerStateListener { state -> render(state) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        headlineView = findViewById(R.id.headline)
        stateView = findViewById(R.id.state)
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
            val headline = state.headline
            headlineView.text = headline ?: ""
            headlineView.visibility = if (headline.isNullOrEmpty()) View.GONE else View.VISIBLE
            stateView.setText(stateText(state))
        }
    }

    private fun stateText(state: PlayerState): String = when (state.uiState) {
        PlayerUiState.IDLE -> IDLE_HINT
        PlayerUiState.LOADING -> "読み込み中…"
        PlayerUiState.PLAYING -> "再生中"
        PlayerUiState.PAUSED -> "一時停止中"
        PlayerUiState.FAILED -> state.errorMessage ?: "読み上げに失敗しました"
    }

    private companion object {
        const val IDLE_HINT = "他アプリから URL を共有すると、本文を読み上げます。"
    }
}