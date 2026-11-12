package com.wireguard.android

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.databinding.Observable
import com.wireguard.android.backend.Tunnel
import com.wireguard.android.model.ObservableTunnel
import com.wireguard.android.model.TunnelManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URI

internal enum class VpnState(val label: String, val tileLabel: String) {
    OFF("VPN off", "Off"),
    CHECKING("Checking connection", "Checking"),
    CONNECTED("Connected", "Connected"),
    UNVERIFIED("Connection unverified", "Check connection")
}

internal data class VpnSnapshot(
    val state: VpnState = VpnState.OFF,
    val transport: String? = null,
    val dns: Boolean? = null,
    val exitIp: String? = null,
    val handshake: Long? = null,
    val message: String? = null
)

internal class VpnHealth(context: Context, private val manager: TunnelManager, private val scope: CoroutineScope) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val mutableSnapshot = MutableStateFlow(VpnSnapshot())
    val snapshot = mutableSnapshot.asStateFlow()
    private var tunnel: ObservableTunnel? = null
    private var job: Job? = null
    private var registered = false
    private var lastNetwork: Pair<Network, String?>? = null

    private val networkObserver = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            scope.launch {
                val signature = network to transportName(capabilities)
                if (signature != lastNetwork) {
                    lastNetwork = signature
                    refresh()
                }
            }
        }

        override fun onLost(network: Network) {
            scope.launch {
                if (network == lastNetwork?.first) {
                    lastNetwork = null
                    refresh()
                }
            }
        }
    }

    private val tunnelObserver = object : Observable.OnPropertyChangedCallback() {
        override fun onPropertyChanged(sender: Observable, propertyId: Int) {
            if (propertyId == BR.state) scope.launch { refresh() }
        }
    }

    fun start() {
        manager.addOnPropertyChangedCallback(object : Observable.OnPropertyChangedCallback() {
            override fun onPropertyChanged(sender: Observable, propertyId: Int) {
                if (propertyId == BR.lastUsedTunnel) scope.launch { trackLastTunnel() }
            }
        })
        scope.launch {
            manager.getTunnels()
            trackLastTunnel()
        }
    }

    private fun trackLastTunnel() {
        val selected = manager.lastUsedTunnel
        if (selected !== tunnel) {
            tunnel?.removeOnPropertyChangedCallback(tunnelObserver)
            tunnel = selected
            selected?.addOnPropertyChangedCallback(tunnelObserver)
        }
        refresh()
    }

    fun refresh() {
        job?.cancel()
        val current = tunnel
        if (current?.state != Tunnel.State.UP) {
            if (registered) {
                connectivity.unregisterNetworkCallback(networkObserver)
                registered = false
                lastNetwork = null
            }
            mutableSnapshot.value = VpnSnapshot()
            return
        }
        if (!registered) {
            connectivity.registerDefaultNetworkCallback(networkObserver)
            registered = true
        }
        val transport = transportName(connectivity.getNetworkCapabilities(connectivity.activeNetwork))
        mutableSnapshot.value = VpnSnapshot(VpnState.CHECKING, transport)
        job = scope.launch {
            delay(700)
            try {
                val expected = current.getConfigAsync().peers.single().endpoint.get().host
                val probe = withContext(Dispatchers.IO) { inspect(expected) }
                val stats = current.getStatisticsAsync()
                val handshake = stats.peers().mapNotNull { stats.peer(it)?.latestHandshakeEpochMillis() }
                    .maxOrNull()?.takeIf { it > 0 }
                val connected = probe.exitIp == expected && handshake != null
                val message = when {
                    connected -> null
                    probe.message != null -> probe.message
                    handshake == null -> "WireGuard has not established a handshake with the server."
                    probe.dns == false -> "DNS lookup failed through the tunnel."
                    probe.exitIp == null -> "The external IP check did not respond."
                    else -> "Traffic did not exit through the expected server IP."
                }
                mutableSnapshot.value = probe.copy(
                    state = if (connected) VpnState.CONNECTED else VpnState.UNVERIFIED,
                    handshake = handshake, message = message
                )
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                mutableSnapshot.value = VpnSnapshot(VpnState.UNVERIFIED, transport,
                    message = "Couldn’t read the tunnel status. Try checking again.")
            }
        }
    }

    private fun inspect(expected: String): VpnSnapshot {
        val network = connectivity.activeNetwork
        val caps = connectivity.getNetworkCapabilities(network)
        val transport = transportName(caps)
        if (network == null || caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) != true) {
            val message = if (caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) == true)
                "Sign in to this Wi-Fi network in Android." else "Android hasn’t established a VPN network yet."
            return VpnSnapshot(transport = transport, message = message)
        }
        val dns = listOf("one.one.one.one", "api.ipify.org").any { host ->
            try {
                network.getAllByName(host).isNotEmpty()
            } catch (_: Exception) {
                false
            }
        }
        if (!dns) return VpnSnapshot(transport = transport, dns = false)

        val primary = fetchIp(network, "https://one.one.one.one/cdn-cgi/trace") { line ->
            line.takeIf { it.startsWith("ip=") }?.removePrefix("ip=")
        }
        val exitIp = if (primary == expected) primary else
            fetchIp(network, "https://api.ipify.org") { it } ?: primary
        return VpnSnapshot(transport = transport, dns = true, exitIp = exitIp)
    }

    private fun fetchIp(network: Network, url: String, extract: (String) -> String?): String? {
        return try {
            val request = network.openConnection(URI(url).toURL()) as HttpURLConnection
            try {
                request.connectTimeout = 5_000
                request.readTimeout = 5_000
                request.instanceFollowRedirects = false
                if (request.responseCode != 200) return null
                val body = request.inputStream.use { String(it.readNBytes(4096), Charsets.UTF_8) }
                body.lineSequence().mapNotNull(extract).map(String::trim)
                    .firstOrNull { android.net.InetAddresses.isNumericAddress(it) }
            } finally {
                request.disconnect()
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun transportName(capabilities: NetworkCapabilities?): String? = when {
        capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> "Wi-Fi"
        capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "Mobile data"
        capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true -> "Ethernet"
        else -> null
    }
}
