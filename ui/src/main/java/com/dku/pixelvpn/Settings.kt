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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import ua.olex.family.*

data class SettingsState(
    val allowLan: Boolean = false,
    /** Always-on and "Block connections without VPN" from Android, when it can tell (tunnel up). */
    val system: Pair<Boolean, Boolean>? = null,
    val server: String? = null,
    val haptics: Boolean = true,
    val version: String = "",
    val tileAdded: Boolean = false,
    val widgetCount: Int = 0,
    val trusted: Set<WifiPoint> = emptySet(),
    val legacy: Set<String> = emptySet(),
    val wifi: WifiPoint? = null,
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
            { if (s.tileAdded) FamilyRow(it, "Quick Settings tile", "Added · Hold the tile to open settings",
                trailing = { EntryIcon(Glyph.CHECK) })
              else FamilyRow(it, "Add Quick Settings tile", "Switch VPN from the notification shade", onClick = onTile) },
            { FamilyRow(it, if (s.widgetCount == 0) "Add widget" else "Add another widget", when (s.widgetCount) {
                0 -> "See status and switch VPN on the home screen"
                1 -> "1 widget added"
                else -> "${s.widgetCount} widgets added"
            }, onClick = onWidget) },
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
fun ProfilePage(server: String?, onBack: () -> Unit, onImport: () -> Unit, onExport: () -> Unit, unreadableProfile: Boolean = false) {
    PageScaffold("WireGuard profile", onBack) {
        HeroCard {
            Symbol(Glyph.VPN_KEY, size = 36.dp, color = MaterialTheme.colorScheme.onPrimaryContainer)
            Text(server ?: if (unreadableProfile) "Can't open profile" else "No profile", style = MaterialTheme.typography.titleLarge)
            Text(if (unreadableProfile) "Unlock to replace the saved profile." else "Your profile is encrypted on this phone. Keep exported files private.")
        }
        FamilyGroup(null, buildList {
            add { FamilyRow(it, if (server == null && !unreadableProfile) "Import profile" else "Replace profile",
                "Choose a WireGuard .conf file", onClick = onImport) }
            if (server != null) add { FamilyRow(it, "Export profile", "Unlock to save a copy with your private key", onClick = onExport) }
        })
    }
}

@Composable
fun NetworksPage(
    s: SettingsState, onBack: () -> Unit,
    onAllowLan: (Boolean) -> Unit = {}, onTrust: (WifiPoint) -> Unit = {}, onForget: (String) -> Unit = {},
    onUntrust: (WifiPoint) -> Unit = {}, onNameWifi: () -> Unit = {}, onProtectElsewhere: (Boolean) -> Unit = {},
) {
    PageScaffold("Network rules", onBack) {
        MainSwitchBar("Auto-connect", s.protectElsewhere, onChange = onProtectElsewhere)
        Text(if (s.system?.first == true) "Android Always-on VPN keeps VPN active, even on trusted Wi-Fi."
            else "Connect on mobile data and untrusted Wi-Fi. Trusted access points turn VPN off even when Auto-connect is off.",
            Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FamilyGroup("Trusted Wi-Fi", buildList {
            when {
                s.wifi != null && !s.wifi.authenticated -> add {
                    FamilyRow(it, s.wifi.name, "Only secured access points can be trusted")
                }
                s.wifi != null && s.wifi !in s.trusted -> add {
                    val point = s.wifi
                    val label = if (point.name in s.legacy) "Confirm access point" else "Trust this access point"
                    FamilyRow(it, point.name, "$label · ${point.bssid.takeLast(8)}", trailing = {
                        HeaderAction(Glyph.ADD, "Trust ${point.name}", { onTrust(point) })
                    })
                }
                s.wifiUnnamed -> add {
                    FamilyRow(it, "Identify this Wi-Fi", "Allow precise location to identify the access point", onClick = onNameWifi)
                }
                s.wifi == null -> add { FamilyRow(it, "No Wi-Fi connection", "Connect to Wi-Fi to add a network") }
            }
            s.trusted.sortedBy { it.name }.forEach { point ->
                val status = if (s.wifi == point) "Connected · Trusted" else "Trusted"
                val label = if (s.trusted.count { it.name == point.name } > 1) "${point.name} · ${point.bssid.takeLast(8)}" else point.name
                add { FamilyRow(it, point.name, "$status · ${point.bssid.takeLast(8)}",
                    trailing = { HeaderAction(Glyph.DELETE, "Remove $label from trusted Wi-Fi", { onUntrust(point) }) }) }
            }
            s.legacy.sorted().forEach { name ->
                add { FamilyRow(it, name, "Inactive · Confirm this access point to trust it again",
                    trailing = { HeaderAction(Glyph.DELETE, "Forget $name", { onForget(name) }) }) }
            }
        })
        FamilyGroup("Local devices", listOf(
            { SwitchRow(it, "Allow local network", if (s.system?.second == true)
                "Android blocks access outside VPN" else "Reach your router, printer and TV while connected",
                s.allowLan, onChange = onAllowLan) },
        ))
    }
}

data class AppEntry(val pkg: String, val label: String, val icon: ImageBitmap?) {
    fun matches(query: String) = query.isBlank() || label.contains(query, true) || pkg.contains(query, true)
}

@Composable
fun AppsPage(
    apps: List<AppEntry>?, saved: Set<String>, onBack: () -> Unit, lockdown: Boolean = false,
    batch: Boolean = false, onChange: suspend (Set<String>) -> Boolean,
) {
    var draft by rememberSaveable { mutableStateOf<List<String>?>(null) }
    var applying by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val selected = draft?.toSet() ?: saved
    fun applyChanges(value: Set<String>) {
        if (applying) return
        applying = true
        scope.launch {
            try {
                if (onChange(value)) draft = null
            } finally {
                applying = false
            }
        }
    }
    fun select(pkg: String, outside: Boolean) {
        val next = if (outside) selected + pkg else selected - pkg
        if (batch || draft != null) draft = if (next == saved) null else next.toList()
        else applyChanges(next)
    }
    fun leave() {
        if (applying) return
        if (draft == null) onBack() else confirm = true
    }
    androidx.activity.compose.BackHandler(draft != null || applying) { leave() }
    if (confirm) {
        FamilyDialog("Discard changes?", { confirm = false },
            confirmButton = { FamilyButton("Discard", { confirm = false; draft = null; onBack() }, kind = ButtonKind.TEXT) },
            dismissButton = { FamilyButton("Keep editing", { confirm = false }, kind = ButtonKind.TEXT) }) {
            Text("Your saved VPN exclusions will stay the same.")
        }
    }
    var query by rememberSaveable { mutableStateOf("") }
    var editing by rememberSaveable { mutableStateOf(false) }
    var outsideOnly by rememberSaveable { mutableStateOf(false) }
    var requestKeyboard by remember { mutableStateOf(false) }
    fun closeSearch() { editing = false; query = "" }
    androidx.activity.compose.BackHandler(editing) { closeSearch() }
    PageScaffold("App exclusions", if (editing) ::closeSearch else ::leave, scroll = false, actions = {
        if (draft != null) FamilyButton("Apply", { applyChanges(selected) }, kind = ButtonKind.PRIMARY, enabled = !applying)
    }) {
        DirectorySearch("Search apps", query, editing, { query = it },
            onOpen = { editing = true; requestKeyboard = true }, onClose = ::closeSearch,
            requestKeyboard = requestKeyboard, onKeyboardRequested = { requestKeyboard = false })
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FamilyChip("All apps", !outsideOnly, { outsideOnly = false })
            FamilyChip("Outside VPN", outsideOnly, { outsideOnly = true })
        }
        if (lockdown) {
            Text("Android blocks internet access for excluded apps.",
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                if (!lockdown) item {
                    Text(if (draft != null) "Apply changes to update VPN routing." else "Selected apps connect without VPN.",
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
                    val pending = excluded != (app.pkg in saved)
                    val showPackage = labelCounts.getValue(app.label.lowercase()) > 1 ||
                        (query.isNotBlank() && !app.label.contains(query, true))
                    FamilyRow(RowPlace(index == 0, index == rows.lastIndex), app.label,
                        if (showPackage) app.pkg.replace(".", ".\u200B") else null,
                        modifier = Modifier.semantics {
                            stateDescription = when {
                                pending && !excluded -> "Will use VPN after Apply"
                                pending && lockdown -> "Internet blocked after Apply"
                                pending -> "Outside VPN after Apply"
                                !excluded -> "Uses VPN"
                                lockdown -> "Internet blocked"
                                else -> "Outside VPN"
                            }
                        }, toggle = excluded, enabled = !applying, highlighted = pending,
                        leading = {
                            if (app.icon != null) Image(app.icon, null, Modifier.size(36.dp))
                            else EntryIcon(Glyph.APPS)
                        }, trailing = { PixelSwitch(excluded) }, onClick = { select(app.pkg, !excluded) })
                }
                if (missing.isNotEmpty()) item { GroupTitle("Not in app list") }
                itemsIndexed(missing, key = { _, pkg -> pkg }) { index, pkg ->
                    FamilyRow(RowPlace(index == 0, index == missing.lastIndex), pkg.replace(".", ".\u200B"), null,
                        trailing = { HeaderAction(Glyph.DELETE, "Remove exclusion for $pkg", { if (!applying) select(pkg, false) }) })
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
    }, scroll = false) {
        if (lines.isEmpty()) EmptyState(Glyph.HISTORY, "No events yet", "Connection events will appear here.")
        else LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(UiTokens.rowGap)) {
            itemsIndexed(lines.asReversed()) { index, line ->
                val time = line.substringBefore("  ", "")
                val message = line.substringAfter("  ")
                val place = RowPlace(index == 0, index == lines.lastIndex)
                if (LocalDensity.current.fontScale > 1.3f || time.isEmpty()) {
                    FamilyRow(place, message, time.ifEmpty { null })
                } else {
                    FamilyRow(place, message, null, leading = {
                        Text(time, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    })
                }
            }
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
        var customize by rememberSaveable { mutableStateOf(false) }
        FamilyGroup(null, listOf(
            { FamilyRow(it, "Preview vibration", "Play the protected connection pattern",
                trailing = { Symbol(Glyph.PLAY_ARROW) },
                onClick = { onTry(Haptics.Cue.PROTECTED, chosen[Haptics.Cue.PROTECTED] ?: 0) }) },
            { FamilyRow(it, "Customize patterns", "Connection, pause and button feedback",
                Modifier.semantics { stateDescription = if (customize) "Expanded" else "Collapsed" },
                trailing = { Symbol(if (customize) Glyph.EXPAND_LESS else Glyph.EXPAND_MORE) },
                onClick = { customize = !customize }) },
        ))
        if (!customize) return@PageScaffold
        Text(if (shaped) "Tap a pattern to preview and save it." else "Some patterns may feel alike on this device.",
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
