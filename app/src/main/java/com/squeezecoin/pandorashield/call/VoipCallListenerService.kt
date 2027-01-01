package com.squeezecoin.pandorashield.call

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.squeezecoin.pandorashield.PandoraApp
import kotlinx.coroutines.launch

/**
 * Watches incoming-call notifications from VoIP apps. These calls never
 * reach CallScreeningService, and Pandora cannot block them.
 */
class VoipCallListenerService : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val extras = sbn.notification.extras ?: return
        val notice = VoipCallParser.parse(
            packageName = sbn.packageName ?: return,
            category = sbn.notification.category,
            title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
            subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString(),
        ) ?: return
        PandoraApp.instance.appScope.launch {
            try {
                VoipCallHandler.handle(this@VoipCallListenerService, sbn.key ?: sbn.id.toString(), notice)
            } catch (error: Exception) {
                com.squeezecoin.pandorashield.engine.ShieldLog.e("VoIP notification handling failed", error)
            }
        }
    }
}
