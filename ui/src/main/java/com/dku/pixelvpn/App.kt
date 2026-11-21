package com.dku.pixelvpn

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Health.init(this)
        Vpn.init(this)
        NetworkRules.register(this) // Android forgets the callback on a restart
    }
}

/**
 * After a reboot, brings the tunnel back if it was on, for when Android's Always-on VPN is off
 * (with Always-on, Android starts it itself and this does nothing: the tunnel is already up).
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        Widgets.refresh(ctx)
        if (!Prefs.wantUp(ctx) || Vpn.permissionIntent(ctx) != null) return
        // Rebooted during a pause: the alarm was re-armed by Vpn.init; it resumes on time.
        if (Prefs.pauseUntil(ctx) > System.currentTimeMillis()) return
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try { Vpn.turn(true) } finally { pending.finish() }
        }
    }
}
