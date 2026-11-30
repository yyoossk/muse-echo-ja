package com.rusty.museecho.gadget

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.rusty.museecho.MainActivity
import com.rusty.museecho.R

/**
 * The model downloads' progress, mirrored into a notification: the
 * downloads run from Setup (or the first-launch offer), and without this
 * the user has to stay on that screen to watch them — a 158 MB pack on a
 * slow line is a long time to stare at a progress bar. One notification
 * (its own channel, a different id from the service's), updated as the
 * percent moves; the callers already dedupe percent changes, so this
 * never posts more often than the number changes.
 */
object DownloadNotify {
    private const val CHANNEL = "download"
    private const val ID = 2

    private fun manager(context: Context): NotificationManager {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "ダウンロード", NotificationManager.IMPORTANCE_LOW),
        )
        return nm
    }

    private fun openIntent(context: Context): PendingIntent =
        PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )

    /** Show or update the progress notification for [label] at [pct] percent,
     * with the speed / time-remaining [detail] when one is known. */
    fun progress(context: Context, label: String, pct: Int, detail: String? = null) {
        val n = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_muse)
            .setContentTitle(label)
            .setContentText("ダウンロード中… ${pct.coerceIn(0, 100)}%" + (detail?.let { "（$it）" } ?: ""))
            .setProgress(100, pct.coerceIn(0, 100), false)
            .setContentIntent(openIntent(context))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        runCatching { manager(context).notify(ID, n) }
    }

    /** Replace the progress notification with the outcome (tap dismisses it). */
    fun finished(context: Context, label: String, ok: Boolean) {
        val n = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_muse)
            .setContentTitle(label)
            .setContentText(if (ok) "ダウンロードが終わりました" else "ダウンロードに失敗しました。設定からやり直してください")
            .setContentIntent(openIntent(context))
            .setAutoCancel(true)
            .build()
        runCatching { manager(context).notify(ID, n) }
    }

    /** Drop the notification entirely (a cancelled download says nothing). */
    fun clear(context: Context) {
        runCatching { manager(context).cancel(ID) }
    }
}
