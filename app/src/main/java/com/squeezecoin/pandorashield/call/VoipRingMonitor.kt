package com.squeezecoin.pandorashield.call

import android.content.Context
import android.media.AudioManager
import android.os.Build
import com.squeezecoin.pandorashield.PandoraApp
import kotlinx.coroutines.launch

/**
 * Warn-only fallback when a VoIP app rings without a parseable notification.
 * This monitor never requests audio focus and never plays sound.
 */
object VoipRingMonitor {
    @Volatile private var started = false
    @Volatile private var lastVoipPackage: String? = null
    @Volatile private var lastVoipAt: Long = 0
    @Volatile private var lastParsedAt: Long = 0
    @Volatile private var lastFallbackAt: Long = 0
    @Volatile private var ringEndedAt: Long = 0

    fun noteVoipPackage(packageName: String) {
        if (!VoipCallParser.isKnownPackage(packageName) || VoipCallParser.isSystemDialer(packageName)) return
        lastVoipPackage = packageName
        lastVoipAt = System.currentTimeMillis()
    }

    fun noteParsedCall() {
        lastParsedAt = System.currentTimeMillis()
    }

    fun noteRingEnded() {
        ringEndedAt = System.currentTimeMillis()
        lastVoipAt = 0
    }

    fun start(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        val audio = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        if (Build.VERSION.SDK_INT >= 31) {
            audio.addOnModeChangedListener(app.mainExecutor) { mode ->
                if (mode == AudioManager.MODE_RINGTONE) maybeFallback(app, "audio mode ringtone")
                if (mode == AudioManager.MODE_NORMAL) {
                    lastVoipPackage?.let { pkg ->
                        PandoraApp.instance.appScope.launch(VoipCallSerial.dispatcher) {
                            VoipCallHandler.endRing(app, pkg, null)
                        }
                    }
                }
            }
        }
    }

    private fun recentVoip(): Boolean =
        lastVoipPackage != null && System.currentTimeMillis() - lastVoipAt <= 120_000

    private fun maybeFallback(context: Context, why: String) {
        val now = System.currentTimeMillis()
        if (now - ringEndedAt <= 15_000) return
        if (now - lastParsedAt <= 8_000) return
        if (now - lastFallbackAt <= 120_000) return
        if (!recentVoip()) return
        val pkg = lastVoipPackage ?: return
        if (VoipRingSession.current(pkg) != null) return
        lastFallbackAt = now
        val appName = VoipCallParser.appName(pkg) ?: pkg
        com.squeezecoin.pandorashield.engine.PandoraLog.i("PandoraVoip", "fallback ring pkg=$pkg reason=$why caller=${VoipCallParser.UNKNOWN_CALLER}")
        val notice = VoipCallNotice(appName, VoipCallParser.UNKNOWN_CALLER, null, true, pkg, missed = false)
        PandoraApp.instance.appScope.launch {
            VoipCallHandler.handle(context, "ring-fallback|$pkg", notice)
        }
    }
}
