package com.squeezecoin.pandorashield.vpn

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import com.squeezecoin.pandorashield.PandoraApp
import kotlinx.coroutines.launch

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        val app = context.applicationContext as? PandoraApp ?: return
        val pending = goAsync()
        app.appScope.launch {
            try {
                val settings = app.repo.settings.current()
                if (settings.shieldEnabled && settings.dnsShield && VpnService.prepare(context) == null) {
                    DnsShieldVpnService.start(context)
                }
            } finally {
                pending.finish()
            }
        }
    }
}
