package com.squeezecoin.pandorashield.notify

import android.app.Notification
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.squeezecoin.pandorashield.PandoraApp
import com.squeezecoin.pandorashield.call.CallStatusFilter
import com.squeezecoin.pandorashield.call.VoipCallHandler
import com.squeezecoin.pandorashield.call.VoipCallParser
import com.squeezecoin.pandorashield.engine.Extractor
import com.squeezecoin.pandorashield.engine.GateVerdict
import com.squeezecoin.pandorashield.engine.ScanKind
import kotlinx.coroutines.launch

/**
 * Logs every notification and scans links, contract addresses, and VoIP calls.
 * Does not request READ_SMS. VoIP calls are warn-only.
 */
class LinkScannerService : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val pkg = sbn.packageName ?: return
        if (pkg == packageName) return
        val extras = sbn.notification.extras
        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val body = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        val text = buildString {
            extras?.getCharSequence(Notification.EXTRA_TEXT)?.let { append(it).append('\n') }
            extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.let { append(it).append('\n') }
            extras?.getCharSequence(Notification.EXTRA_SUB_TEXT)?.let { append(it).append('\n') }
            extras?.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.forEach { append(it).append('\n') }
        }
        val textHash = NotificationDedupe.textHash(title, text)
        val dedupe = NotificationDedupe.key(pkg, sbn.tag, sbn.id, textHash)
        val template = extras?.getString(Notification.EXTRA_TEMPLATE).orEmpty()
        val callStyle = VoipCallParser.isCallStyleTemplate(template)
        val callPerson = callPersonName(extras)
        val subText = extras?.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()
        val parsed = VoipCallParser.parse(
            pkg,
            sbn.notification.category,
            title,
            body ?: text,
            subText = subText,
            callStyle = callStyle,
            callPerson = callPerson,
        )
        val statusBanner = CallStatusFilter.isStatusNotification(title, body ?: text, subText, callPerson)
        val callNotification = !statusBanner && VoipCallParser.isKnownPackage(pkg) &&
            (sbn.notification.category.equals("call", true) || callStyle) &&
            !VoipCallParser.looksMissed(listOfNotNull(title, body, text, subText).joinToString(" "))
        val voip = parsed ?: if (callNotification) {
            VoipCallParser.fallback(pkg, title, body ?: text, subText, callPerson)
        } else {
            null
        }
        if (VoipCallParser.isKnownPackage(pkg) &&
            (sbn.notification.category.equals("call", true) || callStyle || voip != null)
        ) {
            android.util.Log.i(
                "PandoraVoip",
                "notification pkg=$pkg id=${sbn.id} category=${sbn.notification.category} callStyle=$callStyle flags=${sbn.notification.flags} parsed=${voip != null} caller=${voip?.caller}",
            )
        }
        val app = PandoraApp.instance
        app.appScope.launch {
          try {
            if (statusBanner) return@launch
            if (voip != null) {
                val callKey = sbn.tag ?: extras?.getString("android.call.key") ?: sbn.key ?: sbn.id.toString()
                VoipCallHandler.handle(this@LinkScannerService, callKey, voip)
                return@launch
            }
            val settings = app.repo.settings.current()
            if (!settings.shieldEnabled) return@launch
            if (app.repo.receiptsSeen(dedupe)) return@launch
            if (!settings.linkScanner) {
                app.repo.storeNotificationLog(pkg, sbn.postTime, sbn.notification.category, textHash, dedupe, title, text)
                return@launch
            }
            val combined = listOfNotNull(title, text).joinToString("\n")
            val extracted = Extractor.extract(combined)
            if (extracted.isEmpty()) {
                app.repo.storeNotificationLog(pkg, sbn.postTime, sbn.notification.category, textHash, dedupe, title, text)
                return@launch
            }
            val (result, receipt) = app.repo.scanAndStore(
                combined,
                ScanKind.LINK,
                localOnly = false,
                sourceKind = "NOTIFY_ALL",
                dedupeKey = dedupe,
                packageName = pkg,
            )
            val watch = result.flags.any { it.code == "blocked_domain" || it.level == "red" }
            if (result.gate != GateVerdict.PASS || watch) {
                AlertPoster.postScan(this@LinkScannerService, result, receipt.receiptId)
            }
          } catch (error: Exception) {
            com.squeezecoin.pandorashield.engine.ShieldLog.e("Notification scan failed", error)
            if (voip != null) {
                AlertPoster.postVoipWarning(this@LinkScannerService, voip.app, voip.caller.ifBlank { "Unknown" }, null)
            }
          }
        }
    }

    private fun callPersonName(extras: android.os.Bundle?): String? {
        if (extras == null) return null
        val person = if (Build.VERSION.SDK_INT >= 33) {
            extras.getParcelable(Notification.EXTRA_CALL_PERSON, android.app.Person::class.java)
        } else if (Build.VERSION.SDK_INT >= 28) {
            @Suppress("DEPRECATION") extras.getParcelable(Notification.EXTRA_CALL_PERSON) as? android.app.Person
        } else {
            null
        }
        person?.name?.toString()?.takeIf { it.isNotBlank() }?.let { return it }
        person?.uri?.removePrefix("tel:")?.takeIf { it.isNotBlank() }?.let { return it }
        return extras.getCharSequence("android.callPerson")?.toString()
    }
}
