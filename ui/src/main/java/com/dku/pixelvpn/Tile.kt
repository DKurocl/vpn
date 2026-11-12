package com.dku.pixelvpn

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.dku.pixelvpn.Status.on
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** Quick Settings: one tap on or off; the subtitle says where traffic leaves and how fast. */
class VpnTileService : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null

    override fun onStartListening() {
        job?.cancel()
        job = scope.launch { combine(Vpn.phase, Health.check) { p, c -> p to c }.collect { (p, c) -> render(p, c) } }
    }

    override fun onStopListening() { job?.cancel(); job = null }

    override fun onDestroy() { scope.coroutineContext[Job]?.cancel(); super.onDestroy() }

    private fun render(phase: Vpn.Phase, check: Health.Check) {
        val tile = qsTile ?: return
        val kind = Status.of(phase, check.state)
        tile.label = getString(R.string.app_name)
        tile.icon = Icon.createWithResource(this, R.drawable.ic_tile)
        tile.state = when {
            kind == Status.Kind.SETUP -> Tile.STATE_INACTIVE
            kind.on || kind == Status.Kind.CONNECTING -> Tile.STATE_ACTIVE
            else -> Tile.STATE_INACTIVE
        }
        tile.subtitle = when (kind) {
            Status.Kind.PAUSED -> "Paused until " + android.text.format.DateFormat.getTimeFormat(this).format(java.util.Date(Prefs.pauseUntil(this)))
            Status.Kind.PROTECTED -> listOfNotNull(check.city, check.latencyMs?.let { "$it ms" }).joinToString(" · ").ifEmpty { "Protected" }
            else -> Status.short(kind)
        }
        tile.stateDescription = Status.headline(kind)
        tile.updateTile()
    }

    override fun onClick() {
        val needsApp = Vpn.phase.value == Vpn.Phase.NO_PROFILE || Vpn.permissionIntent(this) != null
        if (needsApp) {
            val open = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE))
            return
        }
        // Turning a VPN off from the lock screen is fine; turning it on needs nothing either.
        scope.launch(Dispatchers.IO) { Vpn.toggle() }
    }
}
