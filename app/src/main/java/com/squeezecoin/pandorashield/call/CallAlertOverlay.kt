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

object CallAlertOverlay {
    const val MAX_VISIBLE_MS = 60_000L

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var showing: TextView? = null
    @Volatile private var host: WindowManager? = null
    private val cap = Runnable { dismiss() }

    fun show(context: Context, trusted: Boolean, body: String, receiptId: String?) {
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(context)) return
        main.post { showNow(context.applicationContext, trusted, body) }
    }

    fun dismiss() {
        main.post {
            main.removeCallbacks(cap)
            val view = showing ?: return@post
            try {
                host?.removeView(view)
            } catch (_: Exception) {
            }
            showing = null
            host = null
        }
    }

    private fun showNow(context: Context, trusted: Boolean, body: String) {
        dismissNow()
        try {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val view = TextView(context).apply {
                text = "${CallAlert.title(trusted)}\n$body\nTap to dismiss"
                setTextColor(Color.WHITE)
                setBackgroundColor(if (trusted) 0xFF1B7A3A.toInt() else 0xFFB3261E.toInt())
                setPadding(36, 28, 36, 28)
                textSize = 18f
                setOnClickListener { dismiss() }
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
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    @Suppress("DEPRECATION")
                    WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED,
                PixelFormat.TRANSLUCENT,
            ).apply { gravity = Gravity.TOP }
            wm.addView(view, params)
            showing = view
            host = wm
            main.removeCallbacks(cap)
            main.postDelayed(cap, MAX_VISIBLE_MS)
        } catch (_: Exception) {
        }
    }

    private fun dismissNow() {
        main.removeCallbacks(cap)
        val view = showing ?: return
        try {
            host?.removeView(view)
        } catch (_: Exception) {
        }
        showing = null
        host = null
    }
}
