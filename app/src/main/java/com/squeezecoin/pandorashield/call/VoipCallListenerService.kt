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
        val extras = sbn.notification.extras
        val pkg = sbn.packageName ?: return
        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        val subText = extras?.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()
        val template = extras?.getString(Notification.EXTRA_TEMPLATE)
        val callStyle = VoipCallParser.isCallStyleTemplate(template)
        val channelId = if (android.os.Build.VERSION.SDK_INT >= 26) sbn.notification.channelId else null
        val parsed = VoipCallParser.parse(
            packageName = pkg,
            category = sbn.notification.category,
            title = title,
            text = text,
            subText = subText,
            callStyle = callStyle,
            channelId = channelId,
            tag = sbn.tag,
        )
        if (com.squeezecoin.pandorashield.call.CallStatusFilter.isStatusNotification(title, text, subText)) return
        val facts = VoipNotificationFacts(
            packageName = pkg,
            channelId = channelId,
            category = sbn.notification.category,
            title = title,
            text = text,
            subText = subText,
            callStyle = callStyle,
            tag = sbn.tag,
        )
        val notice = parsed ?: if (
            VoipCallParser.isKnownPackage(pkg) &&
            (sbn.notification.category.equals("call", true) || callStyle) &&
            !(VoipCallParser.isStrictMessagingApp(pkg) && !VoipCallParser.isStrictMessagingCall(facts))
        ) {
            VoipCallParser.fallback(pkg, title, text, subText)
        } else {
            return
        }
        PandoraApp.instance.appScope.launch(VoipCallSerial.dispatcher) {
            try {
                VoipCallHandler.handle(this@VoipCallListenerService, sbn.key ?: sbn.id.toString(), notice)
            } catch (error: Exception) {
                com.squeezecoin.pandorashield.engine.ShieldLog.e("VoIP notification handling failed", error)
                com.squeezecoin.pandorashield.notify.AlertPoster.postVoipWarning(
                    this@VoipCallListenerService,
                    notice.app,
                    notice.caller.ifBlank { "Unknown" },
                    null,
                )
            }
        }
    }
}
