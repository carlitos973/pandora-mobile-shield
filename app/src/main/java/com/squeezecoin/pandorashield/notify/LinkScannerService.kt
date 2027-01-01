package com.squeezecoin.pandorashield.notify

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.squeezecoin.pandorashield.PandoraApp
import com.squeezecoin.pandorashield.engine.Extractor
import com.squeezecoin.pandorashield.engine.ScanKind
import kotlinx.coroutines.launch

/**
 * Watches messaging apps for URLs and Solana addresses. Does not request READ_SMS.
 */
class LinkScannerService : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val pkg = sbn.packageName ?: return
        if (pkg == packageName) return
        if (!WATCHED.any { pkg == it || pkg.startsWith("$it.") }) return
        val extras = sbn.notification.extras ?: return
        val text = buildString {
            extras.getCharSequence(Notification.EXTRA_TITLE)?.let { append(it).append('\n') }
            extras.getCharSequence(Notification.EXTRA_TEXT)?.let { append(it).append('\n') }
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.let { append(it).append('\n') }
            extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.let { append(it).append('\n') }
            extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.forEach { append(it).append('\n') }
        }
        if (text.isBlank()) return
        val extracted = Extractor.extract(text)
        if (extracted.isEmpty()) return
        val app = PandoraApp.instance
        app.appScope.launch {
            val settings = app.repo.settings.current()
            if (!settings.shieldEnabled || !settings.linkScanner) return@launch
            val (result, receipt) = app.repo.scanAndStore(text, ScanKind.LINK, localOnly = false)
            AlertPoster.postScan(this@LinkScannerService, result, receipt.receiptId)
        }
    }

    companion object {
        val WATCHED = setOf(
            "com.google.android.apps.messaging",
            "com.android.mms",
            "com.samsung.android.messaging",
            "com.android.messaging",
            "org.telegram.messenger",
            "org.telegram.messenger.web",
            "org.thunderdog.challegram",
            "com.twitter.android",
            "com.twitter.android.lite",
            "chat.simplex.app",
            "com.whatsapp",
            "com.whatsapp.w4b",
            "org.thoughtcrime.securesms",
            "org.thoughtcrime.securesms.sms",
        )
    }
}
