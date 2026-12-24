package com.dku.pixelvpn

import androidx.annotation.RequiresApi
import androidx.appfunctions.AppFunctionDeclaration
import androidx.appfunctions.AppFunctionSerializable
import androidx.appfunctions.AppFunctionService
import androidx.appfunctions.AppFunctionServiceEntryPoint
import com.dku.pixelvpn.Status.on
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * What Gemini can do with the VPN ("Hey Google, turn on my VPN", "am I protected?"), through
 * Android's App Functions. The KDoc below is what the assistant reads.
 */
@RequiresApi(36) // App Functions arrived in Android 16; only the Pixel's Android 17 binds it.
@AppFunctionServiceEntryPoint(serviceName = "VpnFunctionService", appFunctionXmlFileName = "vpn_functions")
abstract class VpnFunctions : AppFunctionService() {

    /**
     * Turns the user's personal WireGuard VPN (their own server) on or off.
     *
     * @param on True to connect and protect traffic, false to disconnect.
     * @return The VPN's state afterwards, as a short sentence for the user.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun setVpn(on: Boolean): String {
        if (Vpn.phase.first { it != Vpn.Phase.LOADING } == Vpn.Phase.NO_PROFILE) return "The VPN has no profile yet. Open the VPN app to import it."
        if (on && Vpn.permissionIntent(this) != null) return "Open the VPN app once and allow it to run a VPN."
        if (!Vpn.turn(on)) return Vpn.error.value ?: "The VPN couldn't change state."
        if (!on) return "VPN is off."
        Health.refreshIfNeeded()
        val check = withTimeoutOrNull(12_000) { Health.check.first { it.state == Health.State.PROTECTED || it.state == Health.State.PROBLEM } }
        return describe(check)
    }

    /**
     * Tells whether the user's VPN is on and actually protecting traffic, and where traffic leaves.
     *
     * @return The status: on or off, verified, exit location and IP.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    fun getVpnStatus(): VpnStatus {
        Health.refreshIfNeeded()
        val check = Health.check.value
        val kind = Status.of(Vpn.phase.value, check.state)
        return VpnStatus(
            on = kind.on, protected = kind == Status.Kind.PROTECTED,
            location = if (kind.on) check.place.orEmpty() else "",
            exitIp = if (kind.on) check.exitIp.orEmpty() else "",
            summary = when (kind) {
                Status.Kind.LOADING -> "Reading VPN settings."
                Status.Kind.PAUSED -> "VPN is paused."
                Status.Kind.PAUSING -> "VPN is pausing."
                Status.Kind.CONNECTING -> "VPN is connecting."
                Status.Kind.DISCONNECTING -> "VPN is disconnecting."
                Status.Kind.SETUP, Status.Kind.OFF -> "VPN is off."
                else -> describe(check)
            },
        )
    }

    private fun describe(check: Health.Check?) = when (check?.state) {
        Health.State.PROTECTED -> "VPN is on. Traffic leaves through your server${check.place?.let { " in $it" } ?: ""}."
        Health.State.PROBLEM -> "VPN is on, but ${check.message?.replaceFirstChar { it.lowercase() } ?: "the connection isn't verified."}"
        else -> "VPN is on."
    }
}

/** The VPN's state for an assistant. */
@AppFunctionSerializable(isDescribedByKDoc = true)
class VpnStatus(
    /** True while the VPN is connected. */
    val on: Boolean,
    /** True when traffic was verified to leave through the user's server. */
    val protected: Boolean,
    /** Country of the public IPv4 address, or empty when unknown. */
    val location: String,
    /** The public IP websites see, or empty when unknown. */
    val exitIp: String,
    /** The same as one sentence for the user. */
    val summary: String,
)
