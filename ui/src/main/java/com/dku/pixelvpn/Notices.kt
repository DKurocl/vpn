package com.dku.pixelvpn

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.Date

/**
 * The two notifications: a pause counting down (a Live Update chip on Android 16 QPR2+, with
 * "Resume now"), and a heads-up when the VPN went off without being asked to, with "Reconnect".
 */
object Notices {
    private const val PAUSE_CHANNEL = "pause"
    private const val DROP_CHANNEL = "connection"
    private const val PAUSE_ID = 1
    private const val DROP_ID = 2

    private fun nm(ctx: Context) = ctx.getSystemService(NotificationManager::class.java)
    private fun allowed(ctx: Context) =
        ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun open(ctx: Context, turnOn: Boolean = false): PendingIntent {
        val i = Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (turnOn) i.setClassName(ctx, MainActivity.COMMAND_ALIAS).putExtra(MainActivity.EXTRA_TURN, "on")
        return PendingIntent.getActivity(ctx, if (turnOn) 11 else 10, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    fun showPause(ctx: Context, until: Long) {
        if (!allowed(ctx)) return
        nm(ctx).createNotificationChannel(NotificationChannel(PAUSE_CHANNEL, "Pause", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Counts down while the VPN is paused"
        })
        val at = android.text.format.DateFormat.getTimeFormat(ctx).format(Date(until))
        val resume = PendingIntent.getBroadcast(
            ctx, 12, Intent(ctx, PauseReceiver::class.java).setAction(PauseReceiver.ACTION_RESUME)
                .putExtra(PauseReceiver.EXTRA_UNTIL, until),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_CANCEL_CURRENT,
        )
        val b = Notification.Builder(ctx, PAUSE_CHANNEL)
            .setSmallIcon(R.drawable.w_glyph_pause)
            .setContentTitle("VPN paused")
            .setContentText(if (Prefs.networkPause(ctx)) "Back on when the network changes or at $at" else "Back on at $at")
            .setOngoing(true).setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_STATUS)
            .setWhen(until).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
            .setTimeoutAfter(until - System.currentTimeMillis() + 5_000)
            .setContentIntent(open(ctx))
            .addAction(Notification.Action.Builder(null, "Resume now", resume).build())
        // Android 16 QPR2 (36.1) and later: a Live Update, the countdown chip in the status bar.
        if (Build.VERSION.SDK_INT >= 36 && Build.VERSION.SDK_INT_FULL >= Build.VERSION_CODES_FULL.BAKLAVA_1) b.setRequestPromotedOngoing(true)
        nm(ctx).notify(PAUSE_ID, b.build())
    }

    fun hidePause(ctx: Context) = nm(ctx).cancel(PAUSE_ID)

    /** The VPN went off by itself; [why] in one sentence. */
    fun dropped(ctx: Context, why: String) {
        if (!allowed(ctx)) return
        nm(ctx).createNotificationChannel(NotificationChannel(DROP_CHANNEL, "Connection", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "When the VPN goes off without you turning it off"
        })
        val n = Notification.Builder(ctx, DROP_CHANNEL)
            .setSmallIcon(R.drawable.w_glyph_warning)
            .setContentTitle("VPN is off")
            .setContentText(why)
            .setStyle(Notification.BigTextStyle().bigText(why))
            .setCategory(Notification.CATEGORY_ERROR)
            .setContentIntent(open(ctx)).setAutoCancel(true)
            .addAction(Notification.Action.Builder(null, "Reconnect", open(ctx, turnOn = true)).build())
            .build()
        nm(ctx).notify(DROP_ID, n)
    }

    fun clearDropped(ctx: Context) = nm(ctx).cancel(DROP_ID)
}

/** Ends a pause: on time (alarm) or from "Resume now". */
class PauseReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val manualUntil = if (intent.action == ACTION_RESUME) intent.getLongExtra(EXTRA_UNTIL, 0L) else null
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try { Vpn.resume(manualUntil) } finally { pending.finish() }
        }
    }

    companion object {
        const val ACTION_RESUME = "com.dku.pixelvpn.RESUME"
        const val EXTRA_UNTIL = "until"

        private fun alarm(ctx: Context) = PendingIntent.getBroadcast(
            ctx, 13, Intent(ctx, PauseReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        /** USE_EXACT_ALARM is held (sideloaded personal app); the pause ends on the minute. */
        @SuppressLint("MissingPermission")
        fun schedule(ctx: Context, at: Long) {
            val am = ctx.getSystemService(AlarmManager::class.java)
            if (am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarm(ctx))
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarm(ctx))
        }

        fun cancel(ctx: Context) = ctx.getSystemService(AlarmManager::class.java).cancel(alarm(ctx))
    }
}
