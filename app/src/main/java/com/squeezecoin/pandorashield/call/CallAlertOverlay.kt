package com.squeezecoin.pandorashield.call

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import com.squeezecoin.pandorashield.MainActivity

object CallAlertOverlay {
    fun show(context: Context, trusted: Boolean, body: String, receiptId: String?) {
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(context)) return
        Handler(Looper.getMainLooper()).post {
            try {
                val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                val view = TextView(context).apply {
                    text = "${CallAlert.title(trusted)}\n$body"
                    setTextColor(Color.WHITE)
                    setBackgroundColor(if (trusted) 0xFF1B7A3A.toInt() else 0xFFB3261E.toInt())
                    setPadding(36, 28, 36, 28)
                    textSize = 18f
                    setOnClickListener {
                        context.startActivity(
                            Intent(context, MainActivity::class.java).apply {
                                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                                putExtra("receipt_id", receiptId)
                                putExtra("open", "receipts")
                            },
                        )
                    }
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
                }, 8_000)
            } catch (_: Exception) {
            }
        }
    }
}
