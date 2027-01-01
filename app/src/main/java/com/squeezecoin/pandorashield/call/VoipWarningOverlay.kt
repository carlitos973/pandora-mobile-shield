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
    fun showOrNotify(context: Context, notice: VoipCallNotice, reason: String) {
        val title = "${notice.app} call · ${notice.caller}"
        if (Build.VERSION.SDK_INT >= 23 && Settings.canDrawOverlays(context)) {
            Handler(Looper.getMainLooper()).post { show(context, title, reason) }
        } else {
            AlertPoster.postVoipWarning(context, title, reason)
        }
    }

    private fun show(context: Context, title: String, reason: String) {
        try {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val view = TextView(context).apply {
                text = "$title\n$reason\n\nPandora cannot block this call."
                setTextColor(Color.BLACK)
                setBackgroundColor(0xFFF4E04D.toInt())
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
            Handler(Looper.getMainLooper()).postDelayed({
                try {
                    wm.removeView(view)
                } catch (_: Exception) {
                }
            }, 12_000)
        } catch (_: Exception) {
            AlertPoster.postVoipWarning(context, title, reason)
        }
    }
}
