package com.squeezecoin.pandorashield.call

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat

/**
 * Dismisses the call banner when the cellular call is answered or goes idle.
 * Uses TelephonyCallback when READ_PHONE_STATE is already granted. Otherwise the
 * ringing notification lifecycle ends the banner.
 */
object CallStateWatcher {
    @Volatile private var started = false

    fun start(context: Context) {
        if (started) return
        val app = context.applicationContext
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
            return
        }
        val telephony = app.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager ?: return
        started = true
        if (Build.VERSION.SDK_INT >= 31) {
            telephony.registerTelephonyCallback(
                app.mainExecutor,
                object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                    override fun onCallStateChanged(state: Int) = onState(state)
                },
            )
        } else {
            @Suppress("DEPRECATION")
            telephony.listen(
                object : android.telephony.PhoneStateListener() {
                    @Deprecated("Deprecated in Java")
                    override fun onCallStateChanged(state: Int, phoneNumber: String?) = onState(state)
                },
                android.telephony.PhoneStateListener.LISTEN_CALL_STATE,
            )
        }
    }

    fun onState(state: Int) {
        if (state == TelephonyManager.CALL_STATE_OFFHOOK || state == TelephonyManager.CALL_STATE_IDLE) {
            CallAlertOverlay.dismiss()
        }
    }

    fun endsRing(state: Int): Boolean =
        state == TelephonyManager.CALL_STATE_OFFHOOK || state == TelephonyManager.CALL_STATE_IDLE
}
