package com.squeezecoin.pandorashield.notify

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.squeezecoin.pandorashield.MainActivity
import com.squeezecoin.pandorashield.PandoraApp
import com.squeezecoin.pandorashield.R
import com.squeezecoin.pandorashield.call.CallAlert
import com.squeezecoin.pandorashield.engine.GateVerdict
import com.squeezecoin.pandorashield.engine.ScanResult
import java.util.concurrent.atomic.AtomicInteger

object AlertPoster {
    private val ids = AtomicInteger(2000)

    fun postScan(context: Context, result: ScanResult, receiptId: String) {
        val title = "${result.gate.name} · ${result.headline}"
        val body = "${result.subject}\n${result.reason}"
        post(context, title, body, result.gate, receiptId, headsUp = true, bigText = true)
    }

    fun postLinkAlert(context: Context, app: String, sender: String, link: String, verdict: String, reason: String, receiptId: String) {
        post(
            context,
            "$verdict · $app",
            "$sender · $link\n$reason",
            if (verdict.contains("Block", ignoreCase = true) || verdict.contains("Scam", ignoreCase = true)) GateVerdict.BLOCK else GateVerdict.HOLD,
            receiptId,
            headsUp = true,
            bigText = true,
        )
    }

    fun postVoipWarning(
        context: Context,
        app: String,
        caller: String,
        receiptId: String?,
        notifyId: Int? = null,
        packageName: String? = null,
    ) {
        post(
            context,
            CallAlert.NOT_TRUSTED,
            CallAlert.scopedBody("VOIP-NOTIFY · WARN ONLY", null, app, caller, missed = false, friend = false),
            GateVerdict.BLOCK,
            receiptId,
            headsUp = true,
            bigText = false,
            notifyId = notifyId,
            trustPackage = packageName,
            trustName = caller,
            callAlert = true,
        )
    }

    fun postVoipMissed(
        context: Context,
        app: String,
        caller: String,
        receiptId: String?,
        notifyId: Int? = null,
        packageName: String? = null,
    ) {
        post(
            context,
            CallAlert.voipTitle(missed = true, inContacts = false, app = app),
            "VOIP-NOTIFY · WARN ONLY · ${CallAlert.missedLabel(app, caller)}",
            GateVerdict.BLOCK,
            receiptId,
            headsUp = true,
            bigText = false,
            notifyId = notifyId,
            trustPackage = packageName,
            trustName = caller,
        )
    }

    fun postVoipTrusted(
        context: Context,
        app: String,
        caller: String,
        missed: Boolean,
        receiptId: String?,
        notifyId: Int? = null,
        packageName: String? = null,
        scope: String = "IN CONTACTS",
    ) {
        post(
            context,
            CallAlert.TRUSTED,
            CallAlert.scopedBody("VOIP-NOTIFY · WARN ONLY", scope, app, caller, missed, friend = true),
            GateVerdict.PASS,
            receiptId,
            headsUp = false,
            bigText = false,
            notifyId = notifyId,
            trustPackage = packageName,
            trustName = caller,
        )
    }

    fun postVoipInContacts(context: Context, app: String, caller: String, receiptId: String?, notifyId: Int? = null) {
        postVoipTrusted(context, app, caller, missed = false, receiptId = receiptId, notifyId = notifyId)
    }

    fun postCallAlert(
        context: Context,
        trusted: Boolean,
        contactName: String?,
        number: String?,
        receiptId: String?,
        quiet: Boolean,
    ) {
        post(
            context,
            CallAlert.title(trusted),
            listOfNotNull(
                "TELECOM · CAN BLOCK",
                if (trusted && !contactName.isNullOrBlank()) "IN CONTACTS" else null,
                CallAlert.body(contactName, number),
            ).joinToString(" · "),
            if (trusted) GateVerdict.PASS else GateVerdict.BLOCK,
            receiptId,
            headsUp = !quiet,
            bigText = false,
        )
    }

    private fun post(
        context: Context,
        title: String,
        body: String,
        gate: GateVerdict,
        receiptId: String?,
        headsUp: Boolean,
        bigText: Boolean,
        notifyId: Int? = null,
        trustPackage: String? = null,
        trustName: String? = null,
        callAlert: Boolean = false,
    ) {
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
            GateVerdict.CLEAR -> 0xFFB7C0B0.toInt()
            GateVerdict.ISSUER -> 0xFF3D7EFF.toInt()
        }
        val channel = if (headsUp) PandoraApp.CH_ALERTS else PandoraApp.CH_CALLS_QUIET
        val builder = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle(title)
            .setContentText(body)
            .setPriority(if (headsUp) NotificationCompat.PRIORITY_MAX else NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setOngoing(false)
            .setTimeoutAfter(if (callAlert) com.squeezecoin.pandorashield.call.VoipAlertPolicy.TIMEOUT_MS else 0L)
            .setContentIntent(pi)
            .setColor(color)
            .setOnlyAlertOnce(true)
            .setFullScreenIntent(null, false)
        if (headsUp) {
            val publicVersion = NotificationCompat.Builder(context, channel)
                .setSmallIcon(R.drawable.ic_shield)
                .setContentTitle(title)
                .setContentText(body)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .build()
            builder.setPublicVersion(publicVersion)
        }
        if (bigText) builder.setStyle(NotificationCompat.BigTextStyle().bigText(body))
        if (headsUp) {
            builder.setDefaults(NotificationCompat.DEFAULT_ALL)
        }
        if (!trustPackage.isNullOrBlank() && !trustName.isNullOrBlank()) {
            val trust = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra("trust_pkg", trustPackage)
                putExtra("trust_name", trustName)
            }
            val trustPi = PendingIntent.getActivity(
                context,
                ids.incrementAndGet(),
                trust,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(0, "Trust this caller", trustPi)
        }
        try {
            val id = notifyId ?: ids.incrementAndGet()
            NotificationManagerCompat.from(context).notify(id, builder.build())
            val importance = if (headsUp) "HIGH" else "LOW"
            com.squeezecoin.pandorashield.engine.PandoraLog.i("PandoraVoip", "alert posted id=$id importance=$importance channel=$channel")
        } catch (_: SecurityException) {
            // POST_NOTIFICATIONS not granted yet.
        }
    }

    fun cancel(context: Context, notifyId: Int) {
        try {
            NotificationManagerCompat.from(context).cancel(notifyId)
        } catch (_: Exception) {
        }
    }
}
