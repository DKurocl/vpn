package com.dku.pixelvpn

import android.animation.ValueAnimator
import android.app.PendingIntent
import android.os.PowerManager
import android.content.Intent
import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.dku.pixelvpn.Status.busy
import com.dku.pixelvpn.Status.switchOn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

// Android 17 SystemUI stops the first Animatable it receives, even after a static
// icon. Bind a single resting frame so the first transition can play.
internal fun tileIcon(previous: Status.Kind?, kind: Status.Kind, motion: Boolean): Int = when (kind) {
    Status.Kind.PAUSING, Status.Kind.PAUSED -> R.drawable.w_glyph_pause
    Status.Kind.PROBLEM -> R.drawable.w_glyph_warning
    Status.Kind.PROTECTED -> when {
        !motion -> R.drawable.ic_tile_on_still
        previous == null || previous == kind -> R.drawable.ic_tile_on_rest
        else -> R.drawable.ic_tile_on
    }
    Status.Kind.OFF -> when {
        !motion -> R.drawable.ic_tile_off_still
        previous == null || previous == kind -> R.drawable.ic_tile_off_rest
        else -> R.drawable.ic_tile_off
    }
    Status.Kind.CHECKING, Status.Kind.DISCONNECTING, Status.Kind.STALE -> when {
        !motion -> R.drawable.ic_tile_link_still
        previous == null -> R.drawable.ic_tile_link_rest
        previous == Status.Kind.PROTECTED -> R.drawable.ic_tile_unfill
        kind == Status.Kind.CHECKING && previous != Status.Kind.STALE -> R.drawable.ic_tile_link
        else -> R.drawable.ic_tile_link_still
    }
    Status.Kind.SETUP, Status.Kind.LOADING, Status.Kind.CONNECTING ->
        if (motion && previous == null) R.drawable.ic_tile_off_rest else R.drawable.ic_tile_off_still
}

internal fun tileState(kind: Status.Kind) = when {
    kind.busy -> Tile.STATE_UNAVAILABLE
    kind.switchOn -> Tile.STATE_ACTIVE
    else -> Tile.STATE_INACTIVE
}

/** Quick Settings: one tap on or off, with the current protection status. */
class VpnTileService : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    /** The state the tile last showed while the shade is open; null right after it opens. */
    private var shown: Status.Kind? = null

    companion object {
        private val _added = MutableStateFlow<Boolean?>(null)
        val added = _added.asStateFlow()

        fun recordTile(ctx: android.content.Context, present: Boolean) {
            if (_added.value == present) return
            Prefs.setTileAdded(ctx, present)
            _added.value = present
        }
    }

    override fun onTileAdded() = recordTile(this, true)
    override fun onTileRemoved() = recordTile(this, false)

    override fun onStartListening() {
        recordTile(this, true)
        Health.refreshIfNeeded()
        shown = null
        job?.cancel()
        job = scope.launch { combine(Vpn.phase, Health.check) { p, c -> p to c }.collect { (p, c) -> render(p, c) } }
    }

    override fun onStopListening() { job?.cancel(); job = null }

    override fun onDestroy() { scope.coroutineContext[Job]?.cancel(); super.onDestroy() }

    private fun render(phase: Vpn.Phase, check: Health.Check) {
        val tile = qsTile ?: return
        val kind = Status.of(phase, check.state)
        val subtitle = when (kind) {
            Status.Kind.PAUSED -> if (Prefs.networkPause(this)) "This network only"
                else "Paused until " + android.text.format.DateFormat.getTimeFormat(this).format(java.util.Date(Prefs.pauseUntil(this)))
            Status.Kind.OFF -> if (Prefs.offByRule(this)) "Off · Trusted Wi-Fi" else Status.short(kind, check)
            else -> Status.short(kind, check)
        }
        val description = if (kind == Status.Kind.PROBLEM) Status.headline(kind, check) else subtitle
        // Diagnostics can finish after verification. Reposting the same icon restarts its animator.
        if (shown == kind && tile.subtitle == subtitle && tile.stateDescription == description) return
        val motion = ValueAnimator.areAnimatorsEnabled() &&
            getSystemService(PowerManager::class.java)?.isPowerSaveMode != true
        tile.label = getString(R.string.app_name)
        tile.icon = Icon.createWithResource(this, tileIcon(shown, kind, motion))
        tile.state = tileState(kind)
        tile.subtitle = subtitle
        tile.stateDescription = description
        shown = kind
        tile.updateTile()
    }

    override fun onClick() {
        val kind = shown ?: Status.of(Vpn.phase.value, Health.check.value.state)
        if (kind.busy) return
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
