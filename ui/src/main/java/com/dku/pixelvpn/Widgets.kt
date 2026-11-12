package com.dku.pixelvpn

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.SizeF
import android.widget.RemoteViews
import com.dku.pixelvpn.Status.on
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Home and lock-screen widget: a switch in the shape of the state, and where traffic leaves.
 * Small slots get the switch alone; wide ones add the status and this month's data.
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
        val views = RemoteViews(mapOf(SizeF(40f, 40f) to small(ctx), SizeF(150f, 40f) to wide(ctx)))
        ids.forEach { manager.updateAppWidget(it, views) }
    }

    private fun kind() = Status.of(Vpn.phase.value, Health.check.value.state)

    /** Tap: toggle in place; with no profile or no VPN consent yet, open the app instead. */
    private fun click(ctx: Context): PendingIntent {
        val needsApp = Vpn.phase.value == Vpn.Phase.NO_PROFILE || Vpn.permissionIntent(ctx) != null
        return if (needsApp) PendingIntent.getActivity(ctx, 1, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        else PendingIntent.getBroadcast(ctx, 2, Intent(ctx, VpnWidget::class.java).setAction(VpnWidget.ACTION_TOGGLE), PendingIntent.FLAG_IMMUTABLE)
    }

    private fun RemoteViews.button(ctx: Context, k: Status.Kind) {
        setInt(R.id.w_button, "setBackgroundResource", when {
            k == Status.Kind.PROBLEM -> R.drawable.w_button_problem
            k.on -> R.drawable.w_button_on
            k == Status.Kind.CONNECTING -> R.drawable.w_button_busy
            else -> R.drawable.w_button_off
        })
        setImageViewResource(R.id.w_glyph, when {
            k == Status.Kind.PROBLEM -> R.drawable.w_glyph_warning
            k.on -> R.drawable.ic_tile
            else -> R.drawable.w_glyph_power
        })
        setInt(R.id.w_glyph, "setColorFilter", ctx.getColor(when {
            k == Status.Kind.PROBLEM -> R.color.w_on_problem
            k.on -> R.color.w_on_on
            else -> R.color.w_on_off
        }))
        setContentDescription(R.id.w_button, "VPN: ${Status.headline(k)}")
        setOnClickPendingIntent(R.id.w_button, click(ctx))
    }

    private fun small(ctx: Context) = RemoteViews(ctx.packageName, R.layout.widget_small).apply { button(ctx, kind()) }

    private fun wide(ctx: Context) = RemoteViews(ctx.packageName, R.layout.widget_wide).apply {
        val k = kind()
        button(ctx, k)
        val check = Health.check.value
        setTextViewText(R.id.w_title, Status.headline(k))
        val month = Format.bytes(Prefs.usage(ctx, Usage.monthKey(System.currentTimeMillis())))
        setTextViewText(R.id.w_subtitle, when {
            k == Status.Kind.PROTECTED -> listOfNotNull(check.city, "$month this month").joinToString(" · ")
            k == Status.Kind.PROBLEM -> check.message ?: "Check the connection"
            k == Status.Kind.SETUP -> "Open to import your profile"
            else -> "$month this month"
        })
        setOnClickPendingIntent(R.id.w_root, PendingIntent.getActivity(ctx, 3, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
    }
}
