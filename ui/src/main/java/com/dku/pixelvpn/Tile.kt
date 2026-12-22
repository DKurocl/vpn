package com.dku.pixelvpn

import android.animation.ValueAnimator
import android.app.PendingIntent
import android.os.PowerManager
import android.content.Intent
import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.dku.pixelvpn.Status.switchOn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** Only animate a visible change. Reopening the shade starts on the final icon. */
internal fun tileIcon(previous: Status.Kind?, kind: Status.Kind, motion: Boolean): Int = when (kind) {
    Status.Kind.PAUSED -> R.drawable.w_glyph_pause
    Status.Kind.PROBLEM -> R.drawable.w_glyph_warning
    Status.Kind.PROTECTED -> if (motion && previous != null && previous != kind) R.drawable.ic_tile_on
        else R.drawable.ic_tile_on_still
    Status.Kind.OFF, Status.Kind.DISCONNECTING -> if (motion && previous == Status.Kind.PROTECTED)
        R.drawable.ic_tile_off else R.drawable.ic_tile_off_still
    else -> R.drawable.ic_tile_off_still
}

internal fun tileState(kind: Status.Kind) = when {
    kind == Status.Kind.DISCONNECTING -> Tile.STATE_UNAVAILABLE
    kind.switchOn -> Tile.STATE_ACTIVE
    else -> Tile.STATE_INACTIVE
}

/** Quick Settings: one tap on or off; the subtitle says where traffic leaves and how fast. */
class VpnTileService : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    /** The state the tile last showed while the shade is open; null right after it opens. */
    private var shown: Status.Kind? = null

    override fun onStartListening() {
        shown = null
        job?.cancel()
        job = scope.launch { combine(Vpn.phase, Health.check) { p, c -> p to c }.collect { (p, c) -> render(p, c) } }
    }

    override fun onStopListening() { job?.cancel(); job = null }

    override fun onDestroy() { scope.coroutineContext[Job]?.cancel(); super.onDestroy() }

    private fun render(phase: Vpn.Phase, check: Health.Check) {
        val tile = qsTile ?: return
        val kind = Status.of(phase, check.state)
        tile.label = getString(R.string.app_name)
        if (shown != kind) {
            val motion = ValueAnimator.areAnimatorsEnabled() &&
                getSystemService(PowerManager::class.java)?.isPowerSaveMode != true
            tile.icon = Icon.createWithResource(this, tileIcon(shown, kind, motion))
            shown = kind
        }
        tile.state = tileState(kind)
        tile.subtitle = when (kind) {
            Status.Kind.PAUSED -> "Paused until " + android.text.format.DateFormat.getTimeFormat(this).format(java.util.Date(Prefs.pauseUntil(this)))
            Status.Kind.OFF -> if (Prefs.offByRule(this)) "Off · Trusted Wi-Fi" else Status.short(kind)
            Status.Kind.PROTECTED -> listOfNotNull(check.city, check.latencyMs?.let { "$it ms" }).joinToString(" · ").ifEmpty { "Protected" }
            else -> Status.short(kind)
        }
        tile.stateDescription = Status.headline(kind)
        tile.updateTile()
    }

    override fun onClick() {
        val kind = shown ?: Status.of(Vpn.phase.value, Health.check.value.state)
        if (kind == Status.Kind.DISCONNECTING) return
        val needsApp = kind == Status.Kind.SETUP || Vpn.permissionIntent(this) != null
        if (needsApp) {
            val open = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE))
            return
        }
        // Preserve the requested direction even if the connection changes during unlock.
        val change = Runnable { scope.launch(Dispatchers.IO) { Vpn.turnFromSwitch(!kind.switchOn) } }
        if (kind.switchOn && isSecure && isLocked) unlockAndRun(change) else change.run()
    }
}
