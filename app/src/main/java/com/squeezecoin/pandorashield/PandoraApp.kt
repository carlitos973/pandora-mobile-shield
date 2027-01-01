package com.squeezecoin.pandorashield

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.squeezecoin.pandorashield.data.ShieldRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class PandoraApp : Application() {
    lateinit var repo: ShieldRepository
        private set
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        instance = this
        repo = ShieldRepository(this)
        createChannels()
        appScope.launch { repo.seedBlocklistIfNeeded() }
    }

    private fun createChannels() {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_SHIELD, "Shield status", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Persistent notification while the DNS shield is running"
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_ALERTS, "Pandora warnings", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "PASS / HOLD / BLOCK warnings for links, calls, and contract addresses"
                enableVibration(true)
            },
        )
    }

    companion object {
        const val CH_SHIELD = "shield_status"
        const val CH_ALERTS = "pandora_alerts"
        lateinit var instance: PandoraApp
            private set
    }
}
