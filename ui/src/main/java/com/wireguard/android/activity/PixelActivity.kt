package com.wireguard.android.activity

import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.InetAddresses
import android.net.Uri
import android.net.VpnService
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.wireguard.android.Application
import com.wireguard.android.QuickTileService
import com.wireguard.android.R
import com.wireguard.android.VpnState
import com.wireguard.android.backend.Tunnel
import com.wireguard.android.model.ObservableTunnel
import com.wireguard.config.Config
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.Inet4Address

class PixelActivity : ComponentActivity() {
    private val manager get() = Application.getTunnelManager()
    private val health get() = Application.get().vpnHealth
    private var tunnel by mutableStateOf<ObservableTunnel?>(null)
    private var notice by mutableStateOf<String?>(null)
    private var busy by mutableStateOf(false)
    private val permission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == RESULT_OK) changeState(Tunnel.State.UP)
        else notice = "Android needs your permission to start the VPN."
    }
    private val importer = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importProfile(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        lifecycleScope.launch { tunnel = manager.getTunnels().firstOrNull() }
        setContent {
            val context = LocalContext.current
            val colors = if (isSystemInDarkTheme()) dynamicDarkColorScheme(context)
                else dynamicLightColorScheme(context)
            PixelTheme(colors) { Dashboard() }
        }
    }

    private fun importProfile(uri: Uri) = lifecycleScope.launch {
        if (busy) return@launch
        busy = true
        notice = null
        try {
            val config = withContext(Dispatchers.IO) {
                val data = contentResolver.openInputStream(uri)?.use { it.readNBytes(65_537) }
                    ?: error("File unavailable")
                require(data.size in 1..65_536)
                Config.parse(data.inputStream()).also { parsed ->
                    val peer = parsed.peers.single()
                    val routes = peer.allowedIps.map { it.toString() }
                    require(routes.any { it == "0.0.0.0/0" })
                    require(routes.any { it.endsWith("/0") && ':' in it })
                    require(peer.endpoint.isPresent)
                    require(InetAddresses.parseNumericAddress(peer.endpoint.get().host) is Inet4Address)
                    require(parsed.`interface`.includedApplications.isEmpty())
                    require(parsed.`interface`.excludedApplications.isEmpty())
                }
            }
            val existing = tunnel
            if (existing == null) run { tunnel = manager.create("Oracle", config) }
            else {
                existing.setStateAsync(Tunnel.State.DOWN)
                existing.setConfigAsync(config)
            }
            notice = "Profile imported. Connect when you’re ready."
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            notice = "Choose a WireGuard .conf with one peer, a public IPv4 endpoint, and IPv4 and IPv6 default routes."
        } finally {
            busy = false
        }
    }

    private fun toggle() {
        if (tunnel?.state == Tunnel.State.UP) {
            changeState(Tunnel.State.DOWN)
        } else {
            val request = VpnService.prepare(this)
            if (request == null) changeState(Tunnel.State.UP) else permission.launch(request)
        }
    }

    private fun changeState(state: Tunnel.State) = lifecycleScope.launch {
        val current = tunnel ?: return@launch
        if (busy) return@launch
        busy = true
        notice = null
        try {
            current.setStateAsync(state)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            notice = "Android couldn’t change the VPN state. Check your system VPN settings."
        } finally {
            busy = false
        }
    }

    private fun requestTile() {
        getSystemService(StatusBarManager::class.java).requestAddTileService(
            ComponentName(this, QuickTileService::class.java),
            getString(R.string.app_name), Icon.createWithResource(this, R.drawable.ic_tile), mainExecutor
        ) { }
    }

    @Composable
    private fun Dashboard() {
        var showSettings by remember { mutableStateOf(false) }
        var replaceProfile by remember { mutableStateOf(false) }
        var expanded by remember { mutableStateOf(false) }
        val details by health.snapshot.collectAsState()
        val status = details.state
        val imported = tunnel != null
        val enabled = status != VpnState.OFF
        val subtitle = listOfNotNull("Oracle Frankfurt", details.transport).joinToString(" · ")
        val scheme = MaterialTheme.colorScheme
        val caption = when {
            !imported -> "Import your WireGuard profile to connect to Oracle Cloud."
            status == VpnState.CONNECTED -> subtitle
            status == VpnState.CHECKING -> "Checking traffic through your Oracle server."
            status == VpnState.UNVERIFIED -> details.message ?: "Try checking the connection again."
            else -> subtitle
        }
        Scaffold(containerColor = scheme.surface, contentWindowInsets = WindowInsets.safeDrawing) { insets ->
            Column(
                Modifier.fillMaxSize().padding(insets).verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(getString(R.string.app_name), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Medium)
                    TextButton(onClick = { showSettings = true }) { Text("Settings") }
                }
                Surface(
                    shape = RoundedCornerShape(36.dp),
                    color = when (status) {
                        VpnState.CONNECTED -> scheme.primaryContainer
                        VpnState.UNVERIFIED -> scheme.errorContainer
                        else -> scheme.surfaceContainerHigh
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        Modifier.padding(horizontal = 22.dp, vertical = 30.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Surface(shape = RoundedCornerShape(32.dp), color = scheme.surfaceBright,
                            modifier = Modifier.size(96.dp)) {
                            Image(painterResource(R.drawable.ic_launcher_foreground), null,
                                Modifier.fillMaxSize())
                        }
                        Text(if (imported) status.label else "Set up your VPN",
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.SemiBold)
                        Text(caption, style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        Button(
                            onClick = { if (imported) toggle() else importer.launch(arrayOf("*/*")) },
                            enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
                        ) { Text(if (!imported) "Import profile" else if (enabled) "Disconnect" else "Connect") }
                    }
                }
                notice?.let { message ->
                    Surface(color = scheme.secondaryContainer, shape = RoundedCornerShape(24.dp)) {
                        Text(message, Modifier.fillMaxWidth().padding(18.dp),
                            color = scheme.onSecondaryContainer)
                    }
                }
                if (imported) {
                    Surface(color = scheme.surfaceContainer, shape = RoundedCornerShape(28.dp)) {
                        Column(Modifier.fillMaxWidth().padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            TextButton(onClick = { expanded = !expanded },
                                modifier = Modifier.fillMaxWidth()) {
                                Text(if (expanded) "Hide connection details" else "Connection details")
                            }
                            if (expanded) {
                            Detail("Server", "Oracle Cloud")
                            Detail("Public IP", details.exitIp ?: "—")
                            Detail("DNS", when (details.dns) {
                                true -> "Resolved"; false -> "Lookup failed"; null -> "—"
                            })
                            Detail("Last handshake", details.handshake?.let {
                                java.text.DateFormat.getTimeInstance().format(java.util.Date(it))
                            } ?: "—")
                            }
                            if (expanded || status == VpnState.UNVERIFIED) {
                                TextButton(onClick = health::refresh, enabled = enabled && status != VpnState.CHECKING) {
                                    Text(if (status == VpnState.UNVERIFIED) "Retry check" else "Check connection")
                                }
                            }
                        }
                    }
                }
            }
        }
        if (showSettings) {
            AlertDialog(
                onDismissRequest = { showSettings = false },
                title = { Text("Settings") },
                text = {
                    Column {
                        TextButton(onClick = { showSettings = false; requestTile() }) {
                            Text("Add Quick Settings tile")
                        }
                        TextButton(onClick = {
                            showSettings = false
                            startActivity(Intent(Settings.ACTION_VPN_SETTINGS))
                        }) { Text("Android VPN settings") }
                        if (imported) TextButton(onClick = {
                            showSettings = false
                            replaceProfile = true
                        }, enabled = !busy) { Text("Replace WireGuard profile") }
                    }
                },
                confirmButton = { TextButton(onClick = { showSettings = false }) { Text("Done") } }
            )
        }
        if (replaceProfile) {
            AlertDialog(
                onDismissRequest = { replaceProfile = false },
                title = { Text("Replace profile?") },
                text = { Text("Importing a replacement will disconnect the current tunnel.") },
                confirmButton = { TextButton(onClick = {
                    replaceProfile = false
                    importer.launch(arrayOf("*/*"))
                }) { Text("Choose file") } },
                dismissButton = { TextButton(onClick = { replaceProfile = false }) { Text("Cancel") } }
            )
        }
    }

    @Composable
    private fun Detail(label: String, value: String) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value)
        }
    }

}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PixelTheme(colors: ColorScheme, content: @Composable () -> Unit) {
    MaterialExpressiveTheme(colorScheme = colors, content = content)
}
