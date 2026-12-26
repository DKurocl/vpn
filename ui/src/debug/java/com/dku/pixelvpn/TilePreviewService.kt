package com.dku.pixelvpn

import android.graphics.drawable.Icon
import android.service.quicksettings.TileService
import com.dku.pixelvpn.Status.Kind

/** Disabled outside the disposable emulator. Each click advances the preview without touching VPN. */
class TilePreviewService : TileService() {
    private val steps = listOf(Kind.OFF, Kind.CONNECTING, Kind.CHECKING, Kind.PROTECTED)
    private var step = 0
    private var cycle = 0

    override fun onStartListening() = show(null, steps[step])

    override fun onClick() {
        val previous = steps[step]
        step = (step + 1) % steps.size
        // A fast teardown can deliver both states before the next display frame.
        if (previous == Kind.PROTECTED) {
            show(previous, Kind.DISCONNECTING)
            show(Kind.DISCONNECTING, Kind.OFF)
            cycle++
        } else {
            show(previous, steps[step])
        }
    }

    private fun show(previous: Kind?, kind: Kind) {
        val tile = qsTile ?: return
        val id = when {
            cycle == 2 && kind == Kind.CHECKING -> R.drawable.preview_frames
            cycle == 2 && kind == Kind.PROTECTED -> R.drawable.preview_fill
            else -> tileIcon(previous, kind, motion = cycle == 0)
        }
        tile.icon = Icon.createWithResource(this, id)
        tile.state = tileState(kind)
        tile.subtitle = Status.short(kind, Health.Check())
        tile.stateDescription = tile.subtitle
        tile.contentDescription = "VPN preview, " + tile.subtitle
        tile.updateTile()
        android.util.Log.i("VpnTilePreview", "$kind: " + resources.getResourceEntryName(id))
    }
}
