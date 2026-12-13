package dev.knok.webtalk

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon

/** 失敗種別（PLAN Section 2 の registry 命名。表示メッセージは [FailureMessages]）。 */
enum class FailureKind {
    TIMEOUT, HTTP_ERROR, SSL_ERROR, IO_ERROR,
    EXTRACTION_EMPTY, EXTRACTION_ERROR, TTS_UNAVAILABLE, UNCLASSIFIED,
}

/**
 * 失敗種別⇔ユーザーメッセージの対応（T7 / Section 2 registry）。
 * 純粋関数のため JVM unit test で検証できる（決定 #11 と同じ理由）。
 */
object FailureMessages {

    /** 読み込み失敗理由→registry 種別。 */
    fun fromLoad(reason: LoadFailureReason): FailureKind = when (reason) {
        LoadFailureReason.TIMEOUT -> FailureKind.TIMEOUT
        LoadFailureReason.HTTP_ERROR -> FailureKind.HTTP_ERROR
        LoadFailureReason.IO_ERROR -> FailureKind.IO_ERROR
    }

    /** 抽出失敗理由→registry 種別。 */
    fun fromExtract(reason: ExtractFailureReason): FailureKind = when (reason) {
        ExtractFailureReason.EMPTY -> FailureKind.EXTRACTION_EMPTY
        ExtractFailureReason.SCRIPT_ERROR,
        ExtractFailureReason.TIMEOUT, -> FailureKind.EXTRACTION_ERROR
    }

    /** registry の「USER SEES」文言。[statusCode] は HTTP_ERROR 時のみ意味を持つ。 */
    fun messageFor(kind: FailureKind, statusCode: Int? = null): String = when (kind) {
        FailureKind.TIMEOUT -> "読み込みがタイムアウトしました"
        FailureKind.HTTP_ERROR ->
            if (statusCode != null) "ページが開けません（$statusCode）" else "ページが開けません"
        FailureKind.SSL_ERROR -> "安全な接続で開けないページです"
        FailureKind.IO_ERROR -> "接続に失敗しました"
        FailureKind.EXTRACTION_EMPTY -> "本文を取得できませんでした"
        FailureKind.EXTRACTION_ERROR -> "本文の抽出に失敗しました"
        FailureKind.TTS_UNAVAILABLE -> "読み上げエンジンが未準備です"
        FailureKind.UNCLASSIFIED -> "予期しないエラーが発生しました"
    }

    /**
     * ログイン促しを出すか（PR② / ADR-0003）。「**抽出空**のみ」で開始する
     * （<200字閾値は短い正当ページ・エラーページで偽陽性が多いため — PLAN ログイン節）。
     * login wall マーカー検知（サイト毎）は後続。
     */
    fun suggestsLogin(kind: FailureKind): Boolean = kind == FailureKind.EXTRACTION_EMPTY
}

/**
 * セッション失敗の情報。[url] は再試行用にのみ保持し、ログには全文出さない（プライバシー方針）。
 */
data class SessionFailure(
    val kind: FailureKind,
    val statusCode: Int? = null,
    val url: String,
)

/**
 * バックグラウンドでの失敗通知（T7 / CEO スコープ #8「失敗は通知1本で報告」）。
 *
 * [ReadabilityService] のセッション失敗ごとに通知1本を投稿する。種別ごとのメッセージと
 * host を表示（URL 全文は出さない）し、「再試行」アクションで同一 URL のセッションを
 * 再起動する。通知許可未取得（API 33+）ではシステムが静かに破棄する（要求フローは T8）。
 */
class FailureNotifier(private val context: Context) {

    /** 失敗通知1本を投稿する（同 ID で置換されるため常に1本）。 */
    fun notifyFailure(failure: SessionFailure) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_DEFAULT),
        )
        val host = UrlValidator.hostOf(failure.url)
        val message = "${FailureMessages.messageFor(failure.kind, failure.statusCode)}（$host）"
        val openApp = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        // 再試行: ShareActivity と同じ経路（EXTRA_URL → startSession）でセッションを再開する
        val retry = PendingIntent.getService(
            context,
            0,
            Intent(context, ReadabilityService::class.java)
                .putExtra(ReadabilityService.EXTRA_URL, failure.url),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setCategory(Notification.CATEGORY_ERROR)
            .setContentTitle("読み上げに失敗しました")
            .setContentText(message)
            .setContentIntent(openApp)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(context, android.R.drawable.ic_menu_rotate),
                    "再試行",
                    retry,
                ).build(),
            )
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }

    /** 失敗通知を除去する（再試行でセッション再開時に呼び出す）。 */
    fun clear() {
        context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
    }

    companion object {
        private const val CHANNEL_ID = "webtalk_failure"
        private const val CHANNEL_NAME = "失敗"
        const val NOTIFICATION_ID = 2
    }
}