package com.dku.pixelvpn

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** Every icon the app uses, from Material Symbols (rounded), in one place. */
enum class Glyph {
    BACK, CHECK, SETTINGS, SHIELD, VERIFIED, APPS, LAN, ALWAYS_ON, LOCK, PROFILE, EXPORT, IMPORT, TILE, WIDGET,
    HAPTICS, LOG, IP, LOCATION, DNS, IPV6, HANDSHAKE, LATENCY, DOWN, UP, DATA, TIMER, REFRESH, COPY, SEARCH,
    WIFI, CELLULAR, SERVER, WARNING, INFO, POWER, PAUSE, PLAY, PORT,
}

@Composable
fun AppIcon(glyph: Glyph, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurface) {
    val vector = when (glyph) {
        Glyph.BACK -> Icons.AutoMirrored.Rounded.ArrowBack
        Glyph.CHECK -> Icons.Rounded.Check
        Glyph.SETTINGS -> Icons.Rounded.Settings
        Glyph.SHIELD -> Icons.Rounded.Shield
        Glyph.VERIFIED -> Icons.Rounded.VerifiedUser
        Glyph.APPS -> Icons.Rounded.Apps
        Glyph.LAN -> Icons.Rounded.Router
        Glyph.ALWAYS_ON -> Icons.Rounded.Autorenew
        Glyph.LOCK -> Icons.Rounded.Lock
        Glyph.PROFILE -> Icons.Rounded.Key
        Glyph.EXPORT -> Icons.Rounded.SaveAlt
        Glyph.IMPORT -> Icons.Rounded.FileOpen
        Glyph.TILE -> Icons.Rounded.ToggleOn
        Glyph.WIDGET -> Icons.Rounded.Widgets
        Glyph.HAPTICS -> Icons.Rounded.Vibration
        Glyph.LOG -> Icons.Rounded.BugReport
        Glyph.IP -> Icons.Rounded.Public
        Glyph.LOCATION -> Icons.Rounded.Place
        Glyph.DNS -> Icons.Rounded.Dns
        Glyph.IPV6 -> Icons.Rounded.Hub
        Glyph.HANDSHAKE -> Icons.Rounded.Handshake
        Glyph.LATENCY -> Icons.Rounded.Speed
        Glyph.DOWN -> Icons.Rounded.ArrowDownward
        Glyph.UP -> Icons.Rounded.ArrowUpward
        Glyph.DATA -> Icons.Rounded.SwapVert
        Glyph.TIMER -> Icons.Rounded.Timer
        Glyph.REFRESH -> Icons.Rounded.Refresh
        Glyph.COPY -> Icons.Rounded.ContentCopy
        Glyph.SEARCH -> Icons.Rounded.Search
        Glyph.WIFI -> Icons.Rounded.Wifi
        Glyph.CELLULAR -> Icons.Rounded.SignalCellularAlt
        Glyph.SERVER -> Icons.Rounded.Cloud
        Glyph.WARNING -> Icons.Rounded.Warning
        Glyph.INFO -> Icons.Rounded.Info
        Glyph.POWER -> Icons.Rounded.PowerSettingsNew
        Glyph.PAUSE -> Icons.Rounded.Pause
        Glyph.PLAY -> Icons.Rounded.PlayArrow
        Glyph.PORT -> Icons.Rounded.SettingsEthernet
    }
    Icon(vector, contentDescription = null, modifier = modifier.size(24.dp), tint = color)
}
