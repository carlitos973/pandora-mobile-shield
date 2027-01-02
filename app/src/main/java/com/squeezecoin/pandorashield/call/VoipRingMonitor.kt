package com.squeezecoin.pandorashield.call

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Build
import android.os.Handler
import android.os.Looper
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
    @Volatile private var ringtoneHeard = false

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

    fun armCap(context: Context, packageName: String, key: String) {
        val app = context.applicationContext
        Handler(Looper.getMainLooper()).postDelayed({
            val started = ActiveVoipRings.startedAt(packageName) ?: return@postDelayed
            if (!ActiveVoipRings.isRinging(packageName)) return@postDelayed
            if (System.currentTimeMillis() - started < VoipRingLifecycle.CAP_MS) return@postDelayed
            endActiveRing(app, VoipRingLifecycle.CAP)
        }, VoipRingLifecycle.CAP_MS)
    }

    fun start(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        val audio = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        if (Build.VERSION.SDK_INT >= 31) {
            audio.addOnModeChangedListener(app.mainExecutor) { mode ->
                if (mode == AudioManager.MODE_RINGTONE) {
                    ringtoneHeard = true
                    maybeFallback(app, "audio mode ringtone")
                }
                if (mode == AudioManager.MODE_NORMAL && ringtoneHeard) {
                    ringtoneHeard = false
                    endActiveRing(app, VoipRingLifecycle.AUDIO)
                }
            }
        }
        audio.registerAudioPlaybackCallback(
            object : AudioManager.AudioPlaybackCallback() {
                override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>) {
                    val ringing = configs.any { config ->
                        config.audioAttributes.usage == AudioAttributes.USAGE_NOTIFICATION_RINGTONE
                    }
                    if (ringing) {
                        ringtoneHeard = true
                    } else if (ringtoneHeard) {
                        ringtoneHeard = false
                        endActiveRing(app, VoipRingLifecycle.AUDIO)
                    }
                }
            },
            Handler(Looper.getMainLooper()),
        )
    }

    private fun endActiveRing(context: Context, reason: String) {
        val pkg = ActiveVoipRings.ringingPackage() ?: lastVoipPackage ?: return
        if (!ActiveVoipRings.isRinging(pkg) && VoipRingSession.current(pkg) == null) return
        PandoraApp.instance.appScope.launch(VoipCallSerial.dispatcher) {
            val pending = ActiveVoipRings.end(pkg, reason)
            VoipCallHandler.endRing(context, pkg, null, reason)
            // Missed stays unmarked until the ring has ended. A held missed notice
            // is applied only after that end, and only when the call was not answered.
            if (pending != null) {
                VoipCallHandler.handle(context, "missed|$pkg|$reason", pending)
            }
        }
    }

    private fun recentVoip(): Boolean {
        val pkg = lastVoipPackage ?: return false
        if (!ActiveVoipRings.isRinging(pkg) && VoipRingSession.current(pkg) == null) return false
        return System.currentTimeMillis() - lastVoipAt <= 120_000
    }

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
