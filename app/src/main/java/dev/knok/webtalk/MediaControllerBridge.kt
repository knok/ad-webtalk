package dev.knok.webtalk

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.session.MediaSession
import android.media.session.PlaybackState

/**
 * MediaSession とメディア通知のブリッジ（T6 / 決定 #3 の系譜: media3 不採用）。
 *
 * メディア制御サーフェース（セッション・通知・オーディオフォーカス）を 1 つに束ねる。
 * 状態の単一情報源は [ReadabilityService] にあり、このクラスは制御要求（再生/一時停止、
 * フォーカス変化）を [Callbacks] として呼び出し側へ返すだけ。通知にはヘッドライン
 * （記事タイトル）を表示する（CEO 承認スコープ）。
 *
 * 実装は framework API のみ（[MediaSession] / [Notification.MediaStyle] は API 21+、
 * Callback の public コンストラクタは API 26+ で minSdk と充足）。androidx.media に
 * 依存しない理由: minSdk 26 で framework API だけで足りるため依存ゼロを維持できる
 * （経緯: 構築環境の androidx.media artifact が破損していた。詳細はコミットメッセージ参照）。
 */
class MediaControllerBridge(
    private val service: Service,
    private val callbacks: Callbacks,
) {

    /** ブリッジから service への制御要求。 */
    interface Callbacks {
        /** メディアセッションの再生要求（ヘッドフォンボタン等）。 */
        fun onPlayRequested()

        /** メディアセッションの一時停止要求。 */
        fun onPauseRequested()

        /** オーディオフォーカス喪失（自動ポーズの対象。Section 4 リスク表）。 */
        fun onAudioFocusLost()

        /** オーディオフォーカス回復（一時停止からの再開判断は service の責務）。 */
        fun onAudioFocusGained()
    }

    private val audioManager = service.getSystemService(AudioManager::class.java)
    private val notificationManager = service.getSystemService(NotificationManager::class.java)

    private var session: MediaSession? = null
    private var focusRequest: AudioFocusRequest? = null
    private var foregroundPosted = false
    private var headline: String? = null
    private var playing = false
    private var loading = true

    /** チャンネル・セッションを準備する（onCreate から 1 回）。audio focus はセッション開始時
     *  （[showLoading]）にのみ取得し、bind のみでは他音声を邪魔しない。 */
    fun start() {
        createChannel()
        session = MediaSession(service.applicationContext, SESSION_TAG).apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = callbacks.onPlayRequested()
                override fun onPause() = callbacks.onPauseRequested()
            })
            setActive(true)
        }
    }

    /** 「読み込み中」通知でフォアグラウンド化し、audio focus を取得する（startForeground は 1 回のみ）。 */
    fun showLoading() {
        loading = true
        foregroundPosted = true
        requestAudioFocus()
        service.startForeground(NOTIFICATION_ID, buildNotification())
    }

    /** 抽出完了: ヘッドラインを通知へ反映し、再生状態にする。 */
    fun showPlaying(title: String?) {
        headline = title
        loading = false
        playing = true
        updatePlaybackState()
        refreshNotification()
    }

    /** 再生/一時停止状態の反映（通知とセッションの再生状態を更新）。 */
    fun setPlaying(value: Boolean) {
        playing = value
        updatePlaybackState()
        refreshNotification()
    }

    /** フォーカス解放・セッション破棄・フォアグラウンド通知の除去。二度呼んでも安全。 */
    fun release() {
        focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        focusRequest = null
        session?.setActive(false)
        session?.release()
        session = null
        if (foregroundPosted) {
            service.stopForeground(Service.STOP_FOREGROUND_REMOVE)
            foregroundPosted = false
        }
    }

    private fun refreshNotification() {
        if (foregroundPosted) {
            notificationManager.notify(NOTIFICATION_ID, buildNotification())
        }
    }

    /** メディアセッションの再生状態（ロック画面/システム UI 連携）。 */
    private fun updatePlaybackState() {
        session?.setPlaybackState(
            PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE)
                .setState(
                    if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    PlaybackState.PLAYBACK_POSITION_UNKNOWN,
                    1.0f,
                )
                .build(),
        )
    }

    private fun createChannel() {
        // minSdk 26 のため通知チャンネルは常に必須（分岐なし）。
        // IMPORTANCE_LOW はサウンドなし（setSilent 相当の効果をチャンネル側で担保）。
        notificationManager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_LOW),
        )
    }

    private fun requestAudioFocus() {
        // 連続共有で showLoading が二度呼ばれても旧 AudioFocusRequest を残さないよう、
        // 新規取得の前に既存の要求を解放する。
        focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setOnAudioFocusChangeListener { change ->
                when (change) {
                    // 一時的・恒常の喪失とも「喪失」として呼び出し側へ通知（自動ポーズ）。
                    // 一時的喪失は GAIN での自動再開を想定、恒常喪失（AUDIOFOCUS_LOSS）は
                    // 回復を想定しないが、ポーズ状態のままとしてユーザー再開を待つ。
                    // LOSS_TRANSIENT_CAN_DUCK は未処理（音量ダッキングはエンジン依存、v1 は再生継続）。
                    AudioManager.AUDIOFOCUS_LOSS,
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> callbacks.onAudioFocusLost()
                    AudioManager.AUDIOFOCUS_GAIN -> callbacks.onAudioFocusGained()
                }
            }
            .build()
        focusRequest = request
        audioManager.requestAudioFocus(request)
    }

    private fun buildNotification(): Notification {
        val openApp = PendingIntent.getActivity(
            service,
            0,
            Intent(service, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val toggle = PendingIntent.getService(
            service,
            1,
            Intent(service, ReadabilityService::class.java)
                .putExtra(ReadabilityService.EXTRA_COMMAND, ReadabilityService.COMMAND_TOGGLE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(service, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.sym_def_app_icon)
            // framework に CATEGORY_MEDIA_PLAYBACK 定数無いためリテラル（androidx 同名定数値）
            .setCategory(CATEGORY_MEDIA_PLAYBACK)
            .setOnlyAlertOnce(true)
            .setContentTitle(APP_LABEL)
            .setContentText(
                if (loading) "読み込み中…" else headline ?: "読み上げ",
            )
            .setContentIntent(openApp)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .addAction(
                Notification.Action.Builder(
                    // int アイコン版コンストラクタは API 35 で非推奨のため Icon 版を使う
                    Icon.createWithResource(
                        service,
                        if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                    ),
                    if (playing) "一時停止" else "再生",
                    toggle,
                ).build(),
            )
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(session?.sessionToken)
                    .setShowActionsInCompactView(0),
            )
            .build()
    }

    companion object {
        private const val SESSION_TAG = "WebtalkMediaSession"
        private const val CHANNEL_ID = "webtalk_playback"
        private const val CHANNEL_NAME = "読み上げ"
        private const val APP_LABEL = "Webtalk"
        private const val CATEGORY_MEDIA_PLAYBACK = "category_media_playback"
        const val NOTIFICATION_ID = 1
    }
}