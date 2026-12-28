package dev.knok.webtalk

/** 再生画面の UI 状態（CEO #7: 読み込み/再生/失敗の状態表示）。 */
enum class PlayerUiState { IDLE, LOADING, PLAYING, PAUSED, FAILED }

/**
 * 再生状態のスナップショット（bind 画面 ← service）。
 *
 * [sourceUrl] は FAILED 時のみ用（再試行ボタンで同一 URL を再開するため）。
 * [suggestLogin] は FAILED かつ抽出空のとき true（PR②:「ログインが必要かもしれません」
 * 促し＋反応型入口）。メモリのみ保持し、ログにも永続化もしない（プライバシー方針 — URL 全文は出さない）。
 */
data class PlayerState(
    val uiState: PlayerUiState,
    val headline: String? = null,
    val errorMessage: String? = null,
    val sourceUrl: String? = null,
    val speed: Float = 1.0f,
    val suggestLogin: Boolean = false,
    /** 読み上げ中のチャンク index（slider の現在位置）。0 始まり・不明時は 0。 */
    val position: Int = 0,
    /** チャンク総数（slider の max = totalChunks - 1）。0 は不明/IDLE。 */
    val totalChunks: Int = 0,
)

/** 再生状態リスナー。service の状態変化時に main thread で呼ばれる。 */
fun interface PlayerStateListener {
    fun onStateChanged(state: PlayerState)
}

/**
 * 再生コントローラ（bind 画面向けの binder API）。
 *
 * 状態の単一情報源は [ReadabilityService]。ここでは制御要求（再生/一時停止/速度）を
 * service へ転送するだけ。再試行は FAILED 後の service 再起動を伴うため画面側が
 * `startService(EXTRA_URL)` で行う（[PlayerState.sourceUrl] 参照）。
 */
interface PlayerController {
    fun getState(): PlayerState
    fun addListener(listener: PlayerStateListener)
    fun removeListener(listener: PlayerStateListener)
    fun play()
    fun pause()
    fun setSpeed(speed: Float)

    /** 指定チャンク index へ移動する（slider seek）。
     *  PLAYING 中なら即そのチャンクから再開、PAUSED 中なら位置のみ更新
     *  （再生押下でその位置から）。 */
    fun seek(index: Int)
}
