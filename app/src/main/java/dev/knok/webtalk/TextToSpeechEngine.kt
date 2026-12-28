package dev.knok.webtalk

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener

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

    /** 発話終了通知。[speak] に渡した utteranceId がそのまま返る（失敗時 success=false）。 */
    var onUtteranceEnd: ((utteranceId: String, success: Boolean) -> Unit)? = null

    /** 発話開始通知（ADR-0004: slider 位置追跡）。[speak] に渡した utteranceId がそのまま返る。 */
    var onUtteranceStart: ((utteranceId: String) -> Unit)? = null

    /** 終了済と通知した utteranceId の集合。
     *  同一失敗で onError の両オーバーロードを発火するエンジンがあるため、ID 単位で重複排除する
     *  （二重加算による早期セッション終了の防止 — PR #6 レビュー P3）。 */
    private val endedUtterances = mutableSetOf<String>()

    fun initialize() {
        // 再初期化時は旧インスタンスを先に shutdown（バインダ接続のリーク防止）
        tts?.shutdown()
        tts = null
        ready = false
        endedUtterances.clear()
        val gen = ++generation
        tts = TextToSpeech(context.applicationContext) { status ->
            // 再初期化/破棄後の古いインスタンスからのコールバックは無視する
            if (gen == generation) {
                val ok = status == TextToSpeech.SUCCESS
                if (ok) {
                    tts?.setSpeechRate(speed())
                    tts?.setOnUtteranceProgressListener(utteranceListener(gen))
                    ready = true
                }
                onInit?.invoke(ok)
            }
        }
    }

    /** 初期化が成功し読み上げ可能な場合のみ true。 */
    fun isReady(): Boolean = ready

    /** 読み上げ開始。[utteranceId] ごとに終了を [onUtteranceEnd] で受け取れる。
     *  ※ TextToSpeech に pause API は無いため、一時停止は呼び出し側が stop()＋
     *    中断位置の追跡で実装する（ReadabilityService 参照）。 */
    fun speak(text: String, utteranceId: String) {
        tts?.speak(text, TextToSpeech.QUEUE_ADD, null, utteranceId)
    }

    /** 読み上げ中止（キューもクリア）。 */
    fun stop() {
        tts?.stop()
    }

    fun shutdown() {
        generation++
        ready = false
        endedUtterances.clear()
        tts?.shutdown()
        tts = null
    }

    fun setSpeed(rate: Float) {
        prefs().edit().putFloat(KEY_SPEED, rate).apply()
        tts?.setSpeechRate(rate)
    }

    fun speed(): Float = prefs().getFloat(KEY_SPEED, 1.0f)

    /** 世代ガード付きの発話進捗リスナー（再初期化後の古いリスナーを無視する）。
     *  終了通知は utteranceId 単位で初回のみ転送する（onError の二重発火対策 — PR #6 レビュー P3）。 */
    @Suppress("DEPRECATION", "OverridingDeprecatedMember")
    private fun utteranceListener(gen: Int) = object : UtteranceProgressListener() {
        /** utteranceId ごとの終了を初回のみ報告する（後勝ちの重複コールバックは無視）。 */
        private fun report(id: String?, success: Boolean) {
            val key = id.orEmpty()
            if (!endedUtterances.add(key)) return
            if (gen == generation) onUtteranceEnd?.invoke(key, success)
        }

        override fun onStart(utteranceId: String?) {
            if (gen == generation) onUtteranceStart?.invoke(utteranceId.orEmpty())
        }

        override fun onDone(utteranceId: String?) = report(utteranceId, true)

        @Deprecated("API 21 以降は onError(utteranceId, errorCode) が呼ばれる")
        override fun onError(utteranceId: String?) = report(utteranceId, false)

        override fun onError(utteranceId: String?, errorCode: Int) = report(utteranceId, false)
    }

    private fun prefs() =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    companion object {
        private const val PREFS = "webtalk_prefs"
        private const val KEY_SPEED = "tts_speed"
    }
}
