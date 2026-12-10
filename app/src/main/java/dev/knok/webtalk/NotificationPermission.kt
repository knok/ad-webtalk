package dev.knok.webtalk

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/**
 * POST_NOTIFICATIONS ランタイム許可の扱い（T8 / Android 13+）。
 *
 * 再生通知・失敗通知は API 33+ でこの実行時許可が必要。拒否されても再生は継続し
 * 操作も可能（registry: NotificationDenied →「通知なしで再生中」）なため、
 * 要求は一回のみとし、結果でフローをブロックしない。
 *
 * framework API のみを使用する（androidx 不採用 — 決定 #3 の系譜）。
 */
object NotificationPermission {

    /** [ShareActivity] の requestPermissions 識別子。 */
    const val REQUEST_CODE = 1

    /** 通知を投稿できるなら true。API 33 未満はインストール時許可で常に true。 */
    fun isGranted(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    /** ランタイム要求が必要なら true（API 33+ かつ未許可）。 */
    fun shouldRequest(context: Context): Boolean = !isGranted(context)
}