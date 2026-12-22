package com.dku.pixelvpn

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.text.format.DateFormat
import android.util.SizeF
import android.widget.RemoteViews
import com.dku.pixelvpn.Status.on
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.Date

/**
 * Home and lock-screen widget. The switch is a checkable disc that cross-fades between off and on
 * when the launcher applies a change. Small slots: the switch; wide: switch, status and where
 * traffic leaves; tall (the lock-screen hub): a dashboard with this month's data too.
 */
class VpnWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, manager: AppWidgetManager, ids: IntArray) = Widgets.refresh(ctx)

    override fun onReceive(ctx: Context, intent: Intent) {
        super.onReceive(ctx, intent)
        if (intent.action != ACTION_TOGGLE) return
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try { Vpn.toggle() } finally { Widgets.refresh(ctx); pending.finish() }
        }
    }

    companion object { const val ACTION_TOGGLE = "com.dku.pixelvpn.TOGGLE" }
}

object Widgets {
    fun refresh(ctx: Context) {
        val manager = AppWidgetManager.getInstance(ctx) ?: return
        val ids = manager.getAppWidgetIds(ComponentName(ctx, VpnWidget::class.java))
        if (ids.isEmpty()) return
        ids.forEach { manager.updateAppWidget(it, views(ctx)) }
    }

    /** All three layouts; the launcher picks by the slot's size. */
    fun views(ctx: Context) = RemoteViews(
        mapOf(
            SizeF(40f, 40f) to build(ctx, R.layout.widget_small),
            SizeF(150f, 40f) to build(ctx, R.layout.widget_wide),
            SizeF(200f, 130f) to build(ctx, R.layout.widget_dashboard),
        ),
    )

    private fun kind() = Status.of(Vpn.phase.value, Health.check.value.state)

    /** Tap: toggle in place; with no profile or no VPN consent yet, open the app instead. */
    private fun click(ctx: Context): PendingIntent {
        val needsApp = Vpn.phase.value == Vpn.Phase.NO_PROFILE || Vpn.permissionIntent(ctx) != null
        return if (needsApp) PendingIntent.getActivity(ctx, 1, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        else PendingIntent.getBroadcast(ctx, 2, Intent(ctx, VpnWidget::class.java).setAction(VpnWidget.ACTION_TOGGLE), PendingIntent.FLAG_IMMUTABLE)
    }

    private fun pausedUntil(ctx: Context) = "Paused until " + DateFormat.getTimeFormat(ctx).format(Date(Prefs.pauseUntil(ctx)))

    private fun build(ctx: Context, layout: Int) = RemoteViews(ctx.packageName, layout).apply {
        val k = kind()
        val check = Health.check.value
        setCompoundButtonChecked(R.id.w_button, k.on || k == Status.Kind.CONNECTING)
        setImageViewResource(R.id.w_glyph, when {
            k == Status.Kind.PROBLEM -> R.drawable.w_glyph_warning
            k == Status.Kind.PROTECTED -> R.drawable.ic_tile
            k == Status.Kind.CHECKING || k == Status.Kind.CONNECTING -> R.drawable.ic_tile_off_still
            k == Status.Kind.PAUSED -> R.drawable.w_glyph_pause
            else -> R.drawable.w_glyph_power
        })
        setInt(R.id.w_glyph, "setColorFilter", ctx.getColor(if (k.on || k == Status.Kind.CONNECTING) R.color.w_on_on else R.color.w_on_off))
        setContentDescription(R.id.w_button, "VPN: ${Status.headline(k)}")
        setOnClickPendingIntent(R.id.w_button, click(ctx))
        if (layout == R.layout.widget_small) return@apply

        val open = PendingIntent.getActivity(ctx, 3, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        setOnClickPendingIntent(R.id.w_root, open)
        setTextViewText(R.id.w_title, Status.headline(k))
        val month = Format.bytes(Prefs.usage(ctx, Usage.monthKey(System.currentTimeMillis())))
        val where = listOfNotNull(check.place ?: check.city, check.latencyMs?.let { "$it ms" }).joinToString(" · ")
        if (layout == R.layout.widget_wide) {
            setTextViewText(R.id.w_subtitle, when {
                k == Status.Kind.PROTECTED -> listOfNotNull(check.city, "$month this month").joinToString(" · ")
                k == Status.Kind.PROBLEM -> check.message ?: "Check the connection"
                k == Status.Kind.SETUP -> "Open to import your profile"
                k == Status.Kind.PAUSED -> pausedUntil(ctx)
                else -> "$month this month"
            })
            return@apply
        }
        setTextViewText(R.id.w_status, when (k) {
            Status.Kind.PROTECTED, Status.Kind.CHECKING -> check.transport ?: ""
            Status.Kind.PAUSED -> pausedUntil(ctx)
            else -> ""
        })
        setTextViewText(R.id.w_subtitle, when {
            k == Status.Kind.CHECKING -> "Verifying the route"
            k == Status.Kind.CONNECTING -> "Reaching your server"
            k == Status.Kind.DISCONNECTING -> "Closing the tunnel"
            k == Status.Kind.PROTECTED -> where.ifEmpty { "Through your server" }
            k == Status.Kind.PROBLEM -> check.message ?: "Check the connection"
            k == Status.Kind.SETUP -> "Open to import your profile"
            k == Status.Kind.PAUSED -> "Comes back by itself"
            else -> "Tap the switch to connect"
        })
        setTextViewText(R.id.w_month, "$month through your server this month")
    }
}
