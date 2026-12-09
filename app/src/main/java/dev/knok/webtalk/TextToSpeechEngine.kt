package dev.knok.webtalk

import android.content.Context
import android.speech.tts.TextToSpeech

/**
 * OS 標準 TextToSpeech エンジン薄いラッパ（ADR-0001 / Q4）。
 * 初期化は非同期なので、呼び出し側は [onInit] の成功を待ってから [speak] する。
 * 読み上げ速度は SharedPreferences に永続化する（gate 決定: 速度調整＋永続化を v1 に含める）。
 */
class TextToSpeechEngine(private val context: Context) {
    private var tts: TextToSpeech? = null

    /** 初期化成功時のみ true（コールバック前・失敗時は false）。 */
    private var ready = false

    /** 再初期化/破棄時にインクリメントする。古いインスタンスのコールバックを無視するために使う。 */
    private var generation = 0

    /** 初期化成功で true。失敗時呼び出し側（T6）は FailureNotifier で通知する。 */
    var onInit: ((success: Boolean) -> Unit)? = null

    fun initialize() {
        // 再初期化時は旧インスタンスを先に shutdown（バインダ接続のリーク防止）
        tts?.shutdown()
        tts = null
        ready = false
        val gen = ++generation
        tts = TextToSpeech(context.applicationContext) { status ->
            // 再初期化/破棄後の古いインスタンスからのコールバックは無視する
            if (gen == generation) {
                val ok = status == TextToSpeech.SUCCESS
                if (ok) {
                    tts?.setSpeechRate(speed())
                    ready = true
                }
                onInit?.invoke(ok)
            }
        }
    }

    /** 初期化が成功し読み上げ可能な場合のみ true。 */
    fun isReady(): Boolean = ready

    fun speak(text: String) {
        tts?.speak(text, TextToSpeech.QUEUE_ADD, null, "chunk")
    }

    fun stop() {
        tts?.stop()
    }

    fun shutdown() {
        generation++
        ready = false
        tts?.shutdown()
        tts = null
    }

    fun setSpeed(rate: Float) {
        prefs().edit().putFloat(KEY_SPEED, rate).apply()
        tts?.setSpeechRate(rate)
    }

    fun speed(): Float = prefs().getFloat(KEY_SPEED, 1.0f)

    private fun prefs() =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    companion object {
        private const val PREFS = "webtalk_prefs"
        private const val KEY_SPEED = "tts_speed"
    }
}
