package com.squeezecoin.pandorashield.vpn

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import com.squeezecoin.pandorashield.PandoraApp
import kotlinx.coroutines.runBlocking

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        val app = context.applicationContext as? PandoraApp ?: return
        val settings = runBlocking { app.repo.settings.current() }
        if (settings.shieldEnabled && settings.dnsShield && VpnService.prepare(context) == null) {
            DnsShieldVpnService.start(context)
        }
    }
}
