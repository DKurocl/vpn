package com.dku.pixelvpn

import android.app.KeyguardManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.text.format.DateFormat
import android.util.SizeF
import android.widget.RemoteViews
import com.dku.pixelvpn.Status.busy
import com.dku.pixelvpn.Status.stopping
import com.dku.pixelvpn.Status.switchOn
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

    override fun onDeleted(ctx: Context, ids: IntArray) = Widgets.refresh(ctx)

    override fun onReceive(ctx: Context, intent: Intent) {
        super.onReceive(ctx, intent)
        val on = when (intent.action) {
            ACTION_CONNECT -> true
            ACTION_DISCONNECT -> false
            else -> return
        }
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                if (on || !ctx.getSystemService(KeyguardManager::class.java).isDeviceLocked) {
                    Vpn.turnFromSwitch(on)
                }
                Widgets.refresh(ctx)
            } finally { pending.finish() }
        }
    }

    companion object {
        const val ACTION_CONNECT = "com.dku.pixelvpn.CONNECT"
        const val ACTION_DISCONNECT = "com.dku.pixelvpn.DISCONNECT"
    }
}

object Widgets {
    private val _count = kotlinx.coroutines.flow.MutableStateFlow(0)
    val count: kotlinx.coroutines.flow.StateFlow<Int> = _count

    @Synchronized
    fun refresh(ctx: Context) {
        val manager = AppWidgetManager.getInstance(ctx) ?: return
        val ids = manager.getAppWidgetIds(ComponentName(ctx, VpnWidget::class.java))
        _count.value = ids.size
        if (ids.isEmpty()) return
        manager.updateAppWidget(ids, views(ctx))
    }

    /** Use one snapshot across sizes so resizing cannot reveal a different route. */
    fun views(ctx: Context): RemoteViews {
        val check = Health.check.value
        val state = HomeState(Status.of(Vpn.phase.value, check.state), check,
            monthBytes = Prefs.usage(ctx, Usage.monthKey(System.currentTimeMillis())), pauseUntil = Prefs.pauseUntil(ctx),
            offByRule = Prefs.offByRule(ctx), networkPause = Prefs.networkPause(ctx))
        return layouts(ctx, state, click(ctx, state.kind))
    }

    private fun layouts(ctx: Context, state: HomeState, toggle: PendingIntent?) = RemoteViews(
        mapOf(
            SizeF(40f, 40f) to build(ctx, R.layout.widget_small, state, toggle),
            SizeF(150f, 60f) to build(ctx, R.layout.widget_wide, state, toggle, compact = true),
            SizeF(216f, 60f) to build(ctx, R.layout.widget_wide, state, toggle),
            SizeF(320f, 180f) to build(ctx, R.layout.widget_dashboard, state, toggle),
        ),
    )

    /** The picker must never include the owner's real connection or private usage history. */
    internal val sample = HomeState(Status.Kind.PROTECTED,
        Health.Check(Health.State.PROTECTED, transport = "Wi-Fi", place = "Germany", latencyMs = 31),
        monthBytes = 2_400_000_000)

    fun publishPreview(ctx: Context) {
        val manager = AppWidgetManager.getInstance(ctx) ?: return
        val provider = ComponentName(ctx, VpnWidget::class.java)
        val categories = AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN or AppWidgetProviderInfo.WIDGET_CATEGORY_KEYGUARD
        val info = manager.getInstalledProvidersForPackage(ctx.packageName, android.os.Process.myUserHandle())
            .firstOrNull { it.provider == provider } ?: return
        if (info.generatedPreviewCategories and categories != categories) {
            manager.setWidgetPreview(provider, categories, layouts(ctx, sample, null))
        }
    }

    /** Tap: toggle in place; with no profile or no VPN consent yet, open the app instead. */
    private fun click(ctx: Context, kind: Status.Kind): PendingIntent {
        if (kind == Status.Kind.SETUP || Vpn.permissionIntent(ctx) != null) {
            return PendingIntent.getActivity(ctx, 1, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        }
        val action = if (kind.switchOn) VpnWidget.ACTION_DISCONNECT else VpnWidget.ACTION_CONNECT
        return PendingIntent.getBroadcast(ctx, 2, Intent(ctx, VpnWidget::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE)
    }

    internal fun build(
        ctx: Context, layout: Int, state: HomeState, toggle: PendingIntent?, compact: Boolean = false,
    ) = RemoteViews(ctx.packageName, layout).apply {
        val k = state.kind
        val check = state.check
        fun pausedUntil() = if (state.networkPause) "This network only" else "Paused until " + DateFormat.getTimeFormat(ctx).format(Date(state.pauseUntil))
        setCompoundButtonChecked(R.id.w_button, k.switchOn)
        setBoolean(R.id.w_button, "setEnabled", !k.busy)
        setImageViewResource(R.id.w_glyph, when {
            k == Status.Kind.PROBLEM -> R.drawable.w_glyph_warning
            k == Status.Kind.PROTECTED -> R.drawable.ic_tile
            k == Status.Kind.STALE || k == Status.Kind.CHECKING || k == Status.Kind.CONNECTING -> R.drawable.ic_tile_off_still
            k == Status.Kind.PAUSED || k == Status.Kind.PAUSING -> R.drawable.w_glyph_pause
            else -> R.drawable.w_glyph_power
        })
        val (disc, glyph) = when {
            k == Status.Kind.PROTECTED -> R.color.w_good to R.color.w_on_good
            k == Status.Kind.PAUSED || (k == Status.Kind.PROBLEM && !check.unexpectedExit) -> R.color.w_warn to R.color.w_on_warn
            k == Status.Kind.PROBLEM -> R.color.w_bad to R.color.w_on_bad
            k.switchOn -> R.color.w_on to R.color.w_on_on
            else -> R.color.w_off to R.color.w_on_off
        }
        setColorStateList(R.id.w_button, "setBackgroundTintList", disc)
        setColorStateList(R.id.w_glyph, "setImageTintList", glyph)
        setContentDescription(R.id.w_button, "VPN: ${Status.headline(k, check)}. ${Status.switchAction(k)}")
        if (toggle != null) setOnClickPendingIntent(R.id.w_button, toggle)
        if (layout == R.layout.widget_small) return@apply

        if (toggle != null) {
            val open = PendingIntent.getActivity(ctx, 3, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            setOnClickPendingIntent(android.R.id.background, open)
        }
        setTextViewText(R.id.w_title, if (compact && k != Status.Kind.PROTECTED) Status.short(k, check) else Status.headline(k, check))
        val month = Format.bytes(state.monthBytes)
        if (layout == R.layout.widget_wide) {
            setTextViewText(R.id.w_subtitle, when {
                compact && k == Status.Kind.PROTECTED -> check.transport ?: check.place ?: month
                compact && k == Status.Kind.PAUSED && state.networkPause -> "This network"
                compact && k == Status.Kind.PAUSED -> DateFormat.getTimeFormat(ctx).format(Date(state.pauseUntil))
                compact && k == Status.Kind.SETUP -> "Import"
                k == Status.Kind.LOADING -> ""
                k == Status.Kind.CONNECTING -> "Tap to cancel"
                k.stopping -> "Please wait"
                k == Status.Kind.OFF && state.offByRule -> "Trusted Wi-Fi"
                k == Status.Kind.STALE -> "Check route"
                compact && k != Status.Kind.PROBLEM -> month
                k == Status.Kind.PROTECTED -> check.place ?: check.transport ?: "$month this month"
                k == Status.Kind.PROBLEM -> check.message ?: "Check the connection"
                k == Status.Kind.SETUP -> "Open to import your profile"
                k == Status.Kind.PAUSED -> pausedUntil()
                else -> "$month this month"
            })
            return@apply
        }
        setTextViewText(R.id.w_status, when (k) {
            Status.Kind.PROTECTED, Status.Kind.CHECKING -> check.transport ?: ""
            Status.Kind.PAUSED -> pausedUntil()
            else -> ""
        })
        setTextViewText(R.id.w_subtitle, when {
            k == Status.Kind.LOADING -> ""
            k == Status.Kind.STALE -> "Open VPN to check the route"
            k == Status.Kind.CHECKING -> "Verifying the route"
            k == Status.Kind.CONNECTING -> "Reaching your server"
            k.stopping -> "Closing the tunnel"
            k == Status.Kind.PROTECTED -> check.place ?: "Through your server"
            k == Status.Kind.PROBLEM -> check.message ?: "Check the connection"
            k == Status.Kind.SETUP -> "Open to import your profile"
            k == Status.Kind.PAUSED -> "Tap to resume now"
            state.offByRule -> "Off on trusted Wi-Fi"
            else -> "Tap to connect"
        })
        setTextViewText(R.id.w_month, "$month through your server this month")
    }
}
