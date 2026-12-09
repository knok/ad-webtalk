package dev.knok.webtalk

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.util.Log
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * 読み上げフォアグラウンドサービス（T6 / M1 縦スライスの心臓部）。
 *
 * URL → 読み込み（T3）→ 抽出（T4）→ チャンク化（T5）→ TTS のパイプラインを所有し、
 * 状態の単一情報源でもある（PLAN Section 1 設計）。メディア制御サーフェースは
 * [MediaControllerBridge] に委譲する。連続共有時は generation counter で旧パイプラインを
 * 世代断する（[ArticleLoader] のキャンセル規約により WebView も回収される）。
 *
 * 一時停止: OS の TextToSpeech に pause API が無いため stop 実装とし、再開時は
 * 中断チャンクの先頭から読み直す（チャンク粒度。文粒度への改善は TODOS.md 参照）。
 *
 * 失敗時の画面＋通知（FailureNotifier）は T7 スコープ。ここではまずログ＋静かな終了とする。
 */
class ReadabilityService : Service() {

    private lateinit var scope: CoroutineScope
    private lateinit var tts: TextToSpeechEngine
    private lateinit var loader: ArticleLoader
    private lateinit var extractor: ArticleExtractor
    private lateinit var bridge: MediaControllerBridge

    /** 連続共有の世代。古いパイプライン/コールバックを無視するために使う。 */
    private var generation = 0
    private var pipelineJob: Job? = null

    /** セッションがアクティブか（トグル/フォーカスコールバックのガード）。 */
    private var sessionActive = false

    /** 現セッションのチャンク（抽出成功後に設定）。 */
    private var chunks: List<String> = emptyList()

    /** 再開位置（中断チャンクの先頭）とその後の完了数。 */
    private var resumeIndex = 0
    private var endedSinceResume = 0

    /** 一時停止中か（フォーカス回復時の再開判断にも使う）。 */
    private var paused = false

    /** オーディオフォーカス喪失による一時停止なら true。
     *  自動再開するのはこの種のみ（ユーザーの手動一時停止は回復しても再開しない — PR #6 レビュー P2）。 */
    private var pausedByFocusLoss = false

    /** 読み上げ開始（バースト）ごとにインクリメント。utteranceId に含め enqueue 単位で一意にする。 */
    private var speakAttempt = 0

    /** 読み込み中の一時停止で保留されたチャンク（再生ボタンで開始）。 */
    private var pendingChunks: List<String>? = null

    /** TTS 初期化結果のラッチ（失敗を二度待ち続けさないため）。 */
    private var ttsInitResult: Boolean? = null
    private var initCont: CancellableContinuation<Boolean>? = null

    override fun onCreate() {
        super.onCreate()
        scope = CoroutineScope(Job() + Dispatchers.Main.immediate)
        tts = TextToSpeechEngine(this)
        loader = HeadlessWebViewLoader(this)
        extractor = ReadabilityExtractor(this)
        bridge = MediaControllerBridge(
            this,
            object : MediaControllerBridge.Callbacks {
                override fun onPlayRequested() = play()
                override fun onPauseRequested() = pause()

                override fun onAudioFocusLost() {
                    // 一時的/恒常の喪失とも自動ポーズ。自動再開フラグは喪失起点のときだけ。
                    if (sessionActive && !paused) pause(byFocusLoss = true)
                }

                override fun onAudioFocusGained() {
                    // フォーカス喪失起点の一時停止のみ自動再開（ユーザーの手動一時停止は尊重 — PR #6 レビュー P2）
                    if (sessionActive && paused && pausedByFocusLoss) play()
                }
            },
        )
        bridge.start()
        tts.onInit = { success ->
            ttsInitResult = success
            initCont?.resume(success)
            initCont = null
        }
        tts.onUtteranceEnd = { utteranceId, _ -> onUtteranceEnd(utteranceId) }
        tts.initialize()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val url = intent?.getStringExtra(EXTRA_URL)
        if (url != null) {
            startSession(url)
        } else if (intent?.getStringExtra(EXTRA_COMMAND) == COMMAND_TOGGLE) {
            if (sessionActive) {
                if (paused) play() else pause()
            }
        }
        return START_NOT_STICKY
    }

    /** 新しい読み上げセッションを開始する（連続共有は generation で世代断）。 */
    private fun startSession(url: String) {
        val gen = ++generation
        pipelineJob?.cancel()
        tts.stop() // 旧セッションの読み上げ中止（キューもクリア）
        chunks = emptyList()
        resumeIndex = 0
        endedSinceResume = 0
        paused = false
        pausedByFocusLoss = false
        speakAttempt = 0
        pendingChunks = null
        sessionActive = true
        bridge.showLoading()
        // プライバシー方針: URL 全文ではなく host のみログする
        Log.i(TAG, "セッション開始: host=${UrlValidator.hostOf(url)}")
        pipelineJob = scope.launch {
            var page: LoadedArticle? = null
            try {
                val loaded: LoadedArticle = when (val result = loader.load(url)) {
                    is LoadResult.Failure -> {
                        failAndStop("load", result.reason.name)
                        return@launch
                    }

                    is LoadResult.Success -> result.page
                }
                page = loaded
                when (val extracted = extractor.extract(loaded)) {
                    is ExtractResult.Failure -> {
                        failAndStop("extract", extracted.reason.name)
                        return@launch
                    }

                    is ExtractResult.Success -> {
                        bridge.showPlaying(extracted.title)
                        if (!awaitTtsReady()) {
                            failAndStop("tts", "INIT_FAILED")
                            return@launch
                        }
                        val prepared = Chunker.chunk(extracted.text)
                        if (prepared.isEmpty()) {
                            failAndStop("chunk", "EMPTY_TEXT")
                            return@launch
                        }
                        if (paused) {
                            // 読み込み中に一時停止された: 開始はユーザーの再生ボタンに委ねる
                            pendingChunks = prepared
                            bridge.setPlaying(false)
                        } else {
                            chunks = prepared
                            startSpeaking(gen, 0)
                        }
                    }
                }
            } finally {
                // 抽出完了・失敗・キャンセルのいずれでも main thread で WebView を破棄（決定 #12）。
                // TTS は WebView と独立して別スレッドで完走する。
                page?.let { loader.destroy(it) }
            }
        }
    }

    /** chunks[from..] を TTS キューに积んで読み上げ開始する。 */
    private fun startSpeaking(gen: Int, from: Int) {
        resumeIndex = from
        endedSinceResume = 0
        speakAttempt++
        for (index in from until chunks.size) {
            tts.speak(chunks[index], utteranceId(gen, speakAttempt, index))
        }
        Log.i(TAG, "読み上げ開始: ${chunks.size - from} チャンク（$from から）")
    }

    /** TTS 初期化完了を待つ（初期化失敗はラッチ済みなので即返る）。 */
    private suspend fun awaitTtsReady(): Boolean {
        ttsInitResult?.let { return it }
        return suspendCancellableCoroutine { cont ->
            initCont = cont
            cont.invokeOnCancellation { initCont = null }
        }
    }

    /**
     * チャンク終了。全チャンク終了で読み上げ終了 → サービス終了。
     * 自然エラーも終了として数える（壊れたチャンクを飛ばしてハングを防ぐ）。
     */
    private fun onUtteranceEnd(utteranceId: String) {
        // 旧世代のコールバック、および stop() キャンセル後の遅延通知（一時停止後）は無視する
        if (!utteranceId.startsWith("chunk-$generation-")) return
        if (!sessionActive || paused) return
        endedSinceResume++
        if (resumeIndex + endedSinceResume >= chunks.size) {
            Log.i(TAG, "読み上げ完了: ${chunks.size} チャンク")
            finishSession()
        }
    }

    private fun play() {
        if (!sessionActive) return
        paused = false
        pausedByFocusLoss = false
        val pending = pendingChunks
        when {
            pending != null -> {
                chunks = pending
                pendingChunks = null
                startSpeaking(generation, 0)
            }

            resumeIndex < chunks.size -> startSpeaking(generation, resumeIndex)
        }
        bridge.setPlaying(true)
    }

    private fun pause(byFocusLoss: Boolean = false) {
        if (!sessionActive) return
        // TextToSpeech に pause が無いため stop 実装。中断チャンクは再開時に先頭から読み直す。
        paused = true
        pausedByFocusLoss = byFocusLoss
        resumeIndex += endedSinceResume
        endedSinceResume = 0
        pendingChunks = null // 保留分は破棄（再生で最初から）
        tts.stop()
        bridge.setPlaying(false)
    }

    private fun finishSession() {
        sessionActive = false
        chunks = emptyList()
        pendingChunks = null
        bridge.release() // 通知除去・フォーカス解放・セッション破棄
        stopSelf()
    }

    private fun failAndStop(stage: String, reason: String) {
        // T7: FailureNotifier（画面＋通知）へ差し替え予定。ここは v1 ではログ＋静かな終了。
        Log.w(TAG, "セッション失敗: stage=$stage reason=$reason")
        finishSession()
    }

    override fun onDestroy() {
        // 実行中パイプラインとコールバックを無効化して解放
        generation++
        pipelineJob?.cancel()
        sessionActive = false
        tts.shutdown()
        bridge.release()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /** attempt を含むため enqueue 単位で一意（再開時の同一チャンク再送が重複判定されない — PR #6 レビュー P3）。 */
    private fun utteranceId(gen: Int, attempt: Int, index: Int) = "chunk-$gen-$attempt-$index"

    companion object {
        private const val TAG = "WebtalkService"

        /** 読み上げる URL（ShareActivity → サービス）。 */
        const val EXTRA_URL = "dev.knok.webtalk.EXTRA_URL"

        /** メディア通知経由の制御コマンド。 */
        const val EXTRA_COMMAND = "dev.knok.webtalk.EXTRA_COMMAND"
        const val COMMAND_TOGGLE = "toggle"
    }
}