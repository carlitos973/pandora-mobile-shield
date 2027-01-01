package com.squeezecoin.pandorashield.notify

import android.app.Notification
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.squeezecoin.pandorashield.PandoraApp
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
        val voip = VoipCallParser.parse(
            pkg,
            sbn.notification.category,
            title,
            text,
            callStyle = callStyle,
            callPerson = callPerson,
        )
        if (VoipCallParser.PACKAGES.keys.any { pkg == it || pkg.startsWith("$it.") } &&
            (sbn.notification.category.equals("call", true) || callStyle)
        ) {
            android.util.Log.i(
                "PandoraVoip",
                "notification pkg=$pkg id=${sbn.id} category=${sbn.notification.category} callStyle=$callStyle flags=${sbn.notification.flags} parsed=${voip != null} caller=${voip?.caller}",
            )
        }
        val app = PandoraApp.instance
        app.appScope.launch {
          try {
            val settings = app.repo.settings.current()
            if (!settings.shieldEnabled) return@launch
            if (voip != null && settings.callScreen && settings.voipWarnings) {
                val callKey = sbn.tag ?: extras?.getString("android.call.key") ?: sbn.key ?: sbn.id.toString()
                VoipCallHandler.handle(this@LinkScannerService, callKey, voip)
                return@launch
            }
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
            )
            val watch = result.flags.any { it.code == "blocked_domain" || it.level == "red" }
            if (result.gate != GateVerdict.PASS || watch) {
                AlertPoster.postScan(this@LinkScannerService, result, receipt.receiptId)
            }
          } catch (error: Exception) {
            com.squeezecoin.pandorashield.engine.ShieldLog.e("Notification scan failed", error)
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
