package com.squeezecoin.pandorashield.call

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.telecom.TelecomManager
import com.squeezecoin.pandorashield.PandoraApp
import kotlinx.coroutines.launch

/**
 * Warn-only fallback when a VoIP app rings without a parseable notification.
 */
object VoipRingMonitor {
    @Volatile private var started = false
    @Volatile private var lastVoipPackage: String? = null
    @Volatile private var lastVoipAt: Long = 0
    @Volatile private var lastParsedAt: Long = 0
    @Volatile private var lastFallbackAt: Long = 0

    fun noteVoipPackage(packageName: String) {
        if (!VoipCallParser.isKnownPackage(packageName) || VoipCallParser.isSystemDialer(packageName)) return
        lastVoipPackage = packageName
        lastVoipAt = System.currentTimeMillis()
    }

    fun noteParsedCall() {
        lastParsedAt = System.currentTimeMillis()
    }

    fun start(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        val audio = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        if (Build.VERSION.SDK_INT >= 31) {
            audio.addOnModeChangedListener(app.mainExecutor) { mode ->
                if (mode == AudioManager.MODE_RINGTONE) maybeFallback(app, "audio mode ringtone")
            }
        }
        if (Build.VERSION.SDK_INT >= 26) {
            audio.registerAudioPlaybackCallback(
                object : AudioManager.AudioPlaybackCallback() {
                    override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>) {
                        val ringing = configs.any { cfg ->
                            cfg.audioAttributes.usage == AudioAttributes.USAGE_NOTIFICATION_RINGTONE
                        }
                        if (ringing) maybeFallback(app, "ringtone playback")
                    }
                },
                Handler(Looper.getMainLooper()),
            )
        }
        Handler(Looper.getMainLooper()).post(object : Runnable {
            override fun run() {
                if (audio.mode == AudioManager.MODE_RINGTONE) maybeFallback(app, "audio mode ringtone")
                try {
                    val telecom = app.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
                    if (telecom.isInCall && recentVoip()) maybeFallback(app, "telecom in call")
                } catch (_: Exception) {
                }
                Handler(Looper.getMainLooper()).postDelayed(this, 1_000)
            }
        })
    }

    private fun recentVoip(): Boolean =
        lastVoipPackage != null && System.currentTimeMillis() - lastVoipAt <= 120_000

    private fun maybeFallback(context: Context, why: String) {
        val now = System.currentTimeMillis()
        if (now - lastParsedAt <= 8_000) return
        if (now - lastFallbackAt <= 120_000) return
        if (!recentVoip()) return
        val pkg = lastVoipPackage ?: return
        lastFallbackAt = now
        val appName = VoipCallParser.appName(pkg) ?: pkg
        android.util.Log.i("PandoraVoip", "fallback ring pkg=$pkg reason=$why caller=${VoipCallParser.UNKNOWN_CALLER}")
        val notice = VoipCallNotice(appName, VoipCallParser.UNKNOWN_CALLER, null, true, pkg, missed = false)
        PandoraApp.instance.appScope.launch {
            VoipCallHandler.handle(context, "ring-fallback|$pkg|$now", notice)
        }
    }
}
