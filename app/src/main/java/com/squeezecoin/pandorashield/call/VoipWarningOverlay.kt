package com.squeezecoin.pandorashield.call

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import com.squeezecoin.pandorashield.notify.AlertPoster

object VoipWarningOverlay {
    @Volatile private var showing: TextView? = null
    @Volatile private var host: WindowManager? = null

    fun showOrNotify(context: Context, notice: VoipCallNotice, receiptId: String?) {
        if (Build.VERSION.SDK_INT >= 23 && Settings.canDrawOverlays(context)) {
            Handler(Looper.getMainLooper()).post { show(context, notice, receiptId) }
        } else {
            AlertPoster.postVoipWarning(context, notice.app, notice.caller, receiptId)
        }
    }

    fun dismiss() {
        Handler(Looper.getMainLooper()).post {
            val view = showing ?: return@post
            try {
                host?.removeView(view)
            } catch (_: Exception) {
            }
            showing = null
        }
    }

    private fun show(context: Context, notice: VoipCallNotice, receiptId: String?) {
        dismiss()
        val body = CallAlert.voipBody(notice.app, notice.caller)
        try {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val view = TextView(context).apply {
                text = "${CallAlert.NOT_TRUSTED}\n$body"
                setTextColor(Color.WHITE)
                setBackgroundColor(0xFFB3261E.toInt())
                setPadding(36, 28, 36, 28)
                textSize = 16f
            }
            val type = if (Build.VERSION.SDK_INT >= 26) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT,
            ).apply { gravity = Gravity.TOP }
            wm.addView(view, params)
            showing = view
            host = wm
            Handler(Looper.getMainLooper()).postDelayed({ dismiss() }, 12_000)
        } catch (_: Exception) {
            AlertPoster.postVoipWarning(context, notice.app, notice.caller, receiptId)
        }
    }
}
