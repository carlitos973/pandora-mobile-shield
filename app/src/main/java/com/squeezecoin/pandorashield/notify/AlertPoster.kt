package com.squeezecoin.pandorashield.notify

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.squeezecoin.pandorashield.MainActivity
import com.squeezecoin.pandorashield.PandoraApp
import com.squeezecoin.pandorashield.R
import com.squeezecoin.pandorashield.engine.GateVerdict
import com.squeezecoin.pandorashield.engine.ScanResult
import java.util.concurrent.atomic.AtomicInteger

object AlertPoster {
    private val ids = AtomicInteger(2000)

    fun postScan(context: Context, result: ScanResult, receiptId: String) {
        val title = "${result.gate.name} · ${result.headline}"
        val body = "${result.subject}\n${result.reason}"
        post(context, title, body, result.gate, receiptId)
    }

    fun postVoipWarning(context: Context, title: String, reason: String) {
        post(context, "VOIP-NOTIFY · WARN ONLY · $title", "$reason\n\nPandora cannot block this app call.", GateVerdict.HOLD, null)
    }

    fun postCallWarning(context: Context, number: String, reason: String) {
        post(
            context,
            "TELECOM · CAN BLOCK · HOLD",
            "$number\n$reason\n\n${com.squeezecoin.pandorashield.engine.CallRules.OTP_WARNING}",
            GateVerdict.HOLD,
            null,
        )
    }

    private fun post(context: Context, title: String, body: String, gate: GateVerdict, receiptId: String?) {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("receipt_id", receiptId)
            putExtra("open", "receipts")
        }
        val pi = PendingIntent.getActivity(
            context,
            ids.get(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val color = when (gate) {
            GateVerdict.BLOCK -> 0xFFFF5C5C.toInt()
            GateVerdict.HOLD, GateVerdict.INCOMPLETE -> 0xFFFFA94D.toInt()
            GateVerdict.PASS -> 0xFF51CF66.toInt()
            GateVerdict.ISSUER -> 0xFF3D7EFF.toInt()
        }
        val n = NotificationCompat.Builder(context, PandoraApp.CH_ALERTS)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle(title)
            .setContentText(body.lineSequence().first())
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .setColor(color)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(ids.incrementAndGet(), n)
        } catch (_: SecurityException) {
            // POST_NOTIFICATIONS not granted yet.
        }
    }
}
