package com.squeezecoin.pandorashield

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.squeezecoin.pandorashield.data.ShieldRepository
import com.squeezecoin.pandorashield.engine.ShieldLog
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class PandoraApp : Application() {
    lateinit var repo: ShieldRepository
        private set
    private val dbErrors = CoroutineExceptionHandler { _, error ->
        ShieldLog.e("Background shield work failed", error)
    }
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + dbErrors)

    override fun onCreate() {
        super.onCreate()
        instance = this
        repo = ShieldRepository(this)
        runCatching {
            assets.open("official-domains.json").bufferedReader().use { reader ->
                com.squeezecoin.pandorashield.engine.OfficialBrands.loadFrom(
                    reader.readText(),
                    java.io.File(filesDir, com.squeezecoin.pandorashield.engine.OfficialBrands.SYNC_FILE),
                )
            }
        }
        createChannels()
        com.squeezecoin.pandorashield.call.ContactNameCache.start(this)
        com.squeezecoin.pandorashield.call.VoipRingMonitor.start(this)
        com.squeezecoin.pandorashield.call.CallStateWatcher.start(this)
        appScope.launch {
            try {
                repo.refreshScamFeeds()
                repo.rejudgeUnverifiedLinks()
                repo.retryUnverifiedNow()
                while (true) {
                    kotlinx.coroutines.delay(24 * 60 * 60 * 1000L)
                    repo.refreshScamFeeds()
                    repo.retryUnverifiedNow()
                }
            } catch (error: Throwable) {
                ShieldLog.e("Scam feed refresh failed", error as? Exception ?: Exception(error))
            }
        }
        appScope.launch {
            try {
                repo.seedBlocklistIfNeeded()
                val contacts = com.squeezecoin.pandorashield.call.ContactNameCache.ensureLoaded(this@PandoraApp)
                repo.repairCallHistory(contacts)
            } catch (error: Exception) {
                ShieldLog.e("Blocklist seed failed", error)
            }
        }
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
                lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_CALLS_QUIET, "Trusted calls", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Quiet Trusted notice for saved contacts"
            },
        )
    }

    companion object {
        const val CH_SHIELD = "shield_status"
        const val CH_ALERTS = "pandora_alerts"
        const val CH_CALLS_QUIET = "pandora_calls_quiet"
        lateinit var instance: PandoraApp
            private set
    }
}
