package com.dku.pixelvpn

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import ua.olex.family.*

data class SettingsState(
    val allowLan: Boolean = false,
    /** Always-on and "Block connections without VPN" from Android, when it can tell (tunnel up). */
    val system: Pair<Boolean, Boolean>? = null,
    val server: String? = null,
    val haptics: Boolean = true,
    val version: String = "",
    val trusted: Set<String> = emptySet(),
    /** The Wi-Fi the phone is on, when Android names it; null otherwise. */
    val wifiName: String? = null,
    /** On Wi-Fi but Android hides its name (no location access yet). */
    val wifiUnnamed: Boolean = false,
    val protectElsewhere: Boolean = false,
)

internal fun exclusions(count: Int) = when (count) {
    0 -> "No apps excluded"
    1 -> "1 saved exclusion"
    else -> "$count saved exclusions"
}

internal fun networkSummary(count: Int, auto: Boolean, lan: Boolean) = listOfNotNull(
    if (auto) "Auto-connect on" else "Auto-connect off",
    if (count > 0) "$count trusted" else null,
    if (lan) "Local access" else null,
).joinToString(" · ")

@Composable
fun SettingsPage(
    s: SettingsState, onBack: () -> Unit,
    onAndroidVpn: () -> Unit = {},
    onProfile: () -> Unit = {}, onTile: () -> Unit = {}, onWidget: () -> Unit = {},
    onLog: () -> Unit = {}, onVibrations: () -> Unit = {},
) {
    PageScaffold("Settings", onBack) {
        FamilyGroup("Protection", listOf(
            { FamilyRow(it, "Android VPN settings", when {
                s.system == null -> "Always-on VPN and connection blocking"
                s.system.second -> "Connections without VPN blocked"
                s.system.first -> "Always-on VPN enabled"
                else -> "Always-on VPN off"
            }, leading = { AccentDisc(Glyph.ANDROID, Accent.BATTERY) }, onClick = onAndroidVpn) },
            { FamilyRow(it, "WireGuard profile", s.server ?: "Import a .conf file",
                leading = { AccentDisc(Glyph.VPN_KEY, Accent.STORAGE) }, onClick = onProfile) },
        ))
        FamilyGroup("Shortcuts", listOf(
            { FamilyRow(it, "Add Quick Settings tile", "Switch VPN from the notification shade", onClick = onTile) },
            { FamilyRow(it, "Add widget", "See status and switch VPN on the home screen", onClick = onWidget) },
        ))
        FamilyGroup("App", listOf(
            { FamilyRow(it, "Vibration", if (s.haptics) "On for taps and VPN status" else "Off",
                leading = { AccentDisc(Glyph.VIBRATION, Accent.SOUND) }, onClick = onVibrations) },
            { FamilyRow(it, "VPN log", "View connection events",
                leading = { AccentDisc(Glyph.HISTORY, Accent.SYSTEM) }, onClick = onLog) },
            { FamilyRow(it, "Version", s.version) },
        ))
    }
}

@Composable
fun ProfilePage(server: String?, onBack: () -> Unit, onImport: () -> Unit, onExport: () -> Unit) {
    PageScaffold("WireGuard profile", onBack) {
        HeroCard {
            Symbol(Glyph.VPN_KEY, size = 36.dp, color = MaterialTheme.colorScheme.onPrimaryContainer)
            Text(server ?: "No profile", style = MaterialTheme.typography.titleLarge)
            Text("Your profile is encrypted on this phone. Keep exported files private.")
        }
        FamilyGroup(null, buildList {
            add { FamilyRow(it, if (server == null) "Import profile" else "Replace profile",
                "Choose a WireGuard .conf file", onClick = onImport) }
            if (server != null) add { FamilyRow(it, "Export profile", "Unlock to save a copy with your private key", onClick = onExport) }
        })
    }
}

@Composable
fun NetworksPage(
    s: SettingsState, onBack: () -> Unit,
    onAllowLan: (Boolean) -> Unit = {}, onTrust: (String) -> Unit = {},
    onUntrust: (String) -> Unit = {}, onNameWifi: () -> Unit = {}, onProtectElsewhere: (Boolean) -> Unit = {},
) {
    PageScaffold("Network rules", onBack) {
        MainSwitchBar("Auto-connect", s.protectElsewhere, onChange = onProtectElsewhere)
        Text("Connect on mobile data and untrusted Wi-Fi.",
            Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FamilyGroup("Trusted Wi-Fi", buildList {
            when {
                s.wifiName != null && s.wifiName !in s.trusted -> add {
                    FamilyRow(it, s.wifiName, "Turn off VPN on this network", trailing = {
                        HeaderAction(Glyph.ADD, "Trust ${s.wifiName}", { onTrust(s.wifiName) })
                    })
                }
                s.wifiUnnamed -> add {
                    FamilyRow(it, "Identify this Wi-Fi", "Android needs precise location to show its name", onClick = onNameWifi)
                }
                s.wifiName == null -> add { FamilyRow(it, "No Wi-Fi connection", "Connect to Wi-Fi to add a network") }
            }
            s.trusted.sorted().forEach { name ->
                add { FamilyRow(it, name, if (s.wifiName == name) "Connected · Trusted" else "Trusted",
                    trailing = { HeaderAction(Glyph.DELETE, "Remove $name from trusted Wi-Fi", { onUntrust(name) }) }) }
            }
        })
        FamilyGroup("Local devices", listOf(
            { SwitchRow(it, "Allow local network", "Reach your router, printer and TV while connected",
                s.allowLan, onChange = onAllowLan) },
        ))
    }
}

data class AppEntry(val pkg: String, val label: String, val icon: ImageBitmap?) {
    fun matches(query: String) = query.isBlank() || label.contains(query, true) || pkg.contains(query, true)
}

@Composable
fun AppsPage(apps: List<AppEntry>?, selected: Set<String>, onBack: () -> Unit, onChange: (String, Boolean) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var editing by rememberSaveable { mutableStateOf(false) }
    var outsideOnly by rememberSaveable { mutableStateOf(false) }
    var requestKeyboard by remember { mutableStateOf(false) }
    fun closeSearch() { editing = false; query = "" }
    androidx.activity.compose.BackHandler(editing) { closeSearch() }
    PageScaffold("App exclusions", if (editing) ::closeSearch else onBack, scroll = false) {
        DirectorySearch("Search apps", query, editing, { query = it },
            onOpen = { editing = true; requestKeyboard = true }, onClose = ::closeSearch,
            requestKeyboard = requestKeyboard, onKeyboardRequested = { requestKeyboard = false })
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FamilyChip("All apps", !outsideOnly, { outsideOnly = false })
            FamilyChip("Outside VPN", outsideOnly, { outsideOnly = true })
        }
        val messages = remember { Messages() }
        LoadHost(when {
            apps == null -> Load.Loading
            apps.isEmpty() && selected.isEmpty() -> Load.Empty
            else -> Load.Ready(apps)
        }, messages, Modifier.weight(1f).fillMaxWidth(),
            skeleton = {
                Column(verticalArrangement = Arrangement.spacedBy(UiTokens.rowGap)) {
                    repeat(5) { Spacer(Modifier.fillMaxWidth().height(UiTokens.rowMinHeight)
                        .background(Surfaces.card, RoundedCornerShape(UiTokens.innerCorner))) }
                }
            }, empty = { EmptyState(Glyph.APPS, "No apps", "No installed apps to show.") }) { entries ->
            // Keep rows in place while selecting neighbours. Only the explicit filter hides apps.
            val filter = selected.takeIf { outsideOnly }
            val labelCounts = remember(entries) { entries.groupingBy { it.label.lowercase() }.eachCount() }
            val packages = remember(entries) { entries.mapTo(mutableSetOf()) { it.pkg } }
            val rows = remember(entries, filter, query) {
                entries.filter { (filter == null || it.pkg in filter) && it.matches(query) }
            }
            // A saved exclusion can outlive an app or its launcher entry. Keep it removable.
            val missing = remember(packages, filter, query) {
                filter.orEmpty().filter { it !in packages && (query.isBlank() || it.contains(query, true)) }.sorted()
            }
            val browse = rememberLazyListState()
            val results = rememberLazyListState()
            val excludedApps = rememberLazyListState()
            LaunchedEffect(query, outsideOnly) { if (editing) results.scrollToItem(0) }
            val scroll = if (editing) results else if (outsideOnly) excludedApps else browse
            LazyColumn(Modifier.fillMaxSize().imePadding(), state = scroll,
                verticalArrangement = Arrangement.spacedBy(UiTokens.rowGap)) {
                if (!editing) item {
                    Text("Selected apps connect without VPN.",
                        Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (rows.isEmpty() && missing.isEmpty()) item {
                    if (outsideOnly && query.isBlank()) {
                        EmptyState(Glyph.APPS, "No apps excluded", "Choose All apps to add an exclusion.")
                    } else EmptyState(Glyph.SEARCH, "No matches", "Try another app name or package.")
                }
                itemsIndexed(rows, key = { _, app -> app.pkg }) { index, app ->
                    val excluded = app.pkg in selected
                    val showPackage = labelCounts.getValue(app.label.lowercase()) > 1 ||
                        (query.isNotBlank() && !app.label.contains(query, true))
                    FamilyRow(RowPlace(index == 0, index == rows.lastIndex), app.label,
                        if (showPackage) app.pkg.replace(".", ".\u200B") else null, toggle = excluded,
                        leading = {
                            if (app.icon != null) Image(app.icon, null, Modifier.size(36.dp))
                            else EntryIcon(Glyph.APPS)
                        }, trailing = { PixelSwitch(excluded) }, onClick = { onChange(app.pkg, !excluded) })
                }
                if (missing.isNotEmpty()) item { GroupTitle("Not in app list") }
                itemsIndexed(missing, key = { _, pkg -> pkg }) { index, pkg ->
                    FamilyRow(RowPlace(index == 0, index == missing.lastIndex), pkg.replace(".", ".\u200B"), null,
                        trailing = { HeaderAction(Glyph.DELETE, "Remove exclusion for $pkg", { onChange(pkg, false) }) })
                }
            }
        }
    }
}

@Composable
fun LogPage(lines: List<String>, onBack: () -> Unit, onCopy: () -> Unit, onClear: () -> Unit) {
    PageScaffold("VPN log", onBack, actions = {
        if (lines.isNotEmpty()) {
            HeaderAction(Glyph.CONTENT_COPY, "Copy", onCopy)
            HeaderAction(Glyph.DELETE, "Clear", onClear)
        }
    }) {
        if (lines.isEmpty()) EmptyState(Glyph.HISTORY, "No events yet", "Connection events will appear here.")
        else HeroCard(container = Surfaces.card) {
            Text(lines.joinToString("\n"), style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
        }
    }
}

@Composable
fun VibrationsContent(
    chosen: Map<Haptics.Cue, Int>, shaped: Boolean, enabled: Boolean = true,
    onBack: () -> Unit = {}, onEnabled: (Boolean) -> Unit = {}, onTry: (Haptics.Cue, Int) -> Unit = { _, _ -> },
) {
    PageScaffold("Vibration", onBack) {
        MainSwitchBar("Use vibration", enabled, onChange = onEnabled)
        if (!enabled) return@PageScaffold
        Text(if (shaped) "Patterns tuned for this phone. Tap to preview and save." else "Tap a pattern to preview and save it.",
            Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Haptics.Cue.entries.forEach { cue ->
            HeroCard(container = Surfaces.card) {
                Text(cue.title, style = MaterialTheme.typography.titleMedium)
                Text(cue.meaning, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                ConnectedChoice(Haptics.takes.getValue(cue).map { it.name }, chosen[cue] ?: 0, { onTry(cue, it) })
                FamilyButton("Replay", { onTry(cue, chosen[cue] ?: 0) }, kind = ButtonKind.TEXT, glyph = Glyph.VIBRATION)
            }
        }
    }
}
