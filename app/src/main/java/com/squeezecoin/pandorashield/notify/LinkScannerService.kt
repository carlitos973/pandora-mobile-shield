package com.squeezecoin.pandorashield.notify

import android.app.Notification
import android.app.Person
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.squeezecoin.pandorashield.BuildConfig
import com.squeezecoin.pandorashield.PandoraApp
import com.squeezecoin.pandorashield.call.CallStatusFilter
import com.squeezecoin.pandorashield.call.VoipCallHandler
import com.squeezecoin.pandorashield.call.VoipCallParser
import com.squeezecoin.pandorashield.call.VoipNotificationFacts
import com.squeezecoin.pandorashield.call.VoipConversationCache
import com.squeezecoin.pandorashield.call.VoipRingMonitor
import com.squeezecoin.pandorashield.call.VoipRingSession
import com.squeezecoin.pandorashield.engine.Extractor
import com.squeezecoin.pandorashield.engine.GateVerdict
import com.squeezecoin.pandorashield.engine.ScanKind
import kotlinx.coroutines.launch

/**
 * Logs every notification and scans links, contract addresses, and VoIP calls.
 * Does not request READ_SMS. VoIP calls are warn-only.
 */
class LinkScannerService : NotificationListenerService() {
    override fun onListenerConnected() {
        VoipRingMonitor.start(this)
        android.util.Log.i("PandoraVoip", "listener connected, scanning active notifications")
        try {
            activeNotifications?.forEach { onNotificationPosted(it) }
        } catch (error: Exception) {
            android.util.Log.i("PandoraVoip", "active notification scan failed ${error.javaClass.simpleName}")
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val pkg = sbn.packageName ?: return
        val tag = sbn.tag
        val category = sbn.notification.category
        if (VoipCallParser.isCallPosted(category, tag)) {
            android.util.Log.i(
                "PandoraVoip",
                "posted pkg=$pkg tag=$tag id=${sbn.id} category=$category group=${sbn.groupKey} key=${sbn.key}",
            )
        }
        if (pkg == packageName) return
        try {
            handlePosted(sbn)
        } catch (error: Exception) {
            android.util.Log.i("PandoraVoip", "posted handler failed pkg=$pkg tag=$tag ${error.javaClass.simpleName}: ${error.message}")
        }
    }

    private fun handlePosted(sbn: StatusBarNotification) {
        val pkg = sbn.packageName ?: return
        val extras = sbn.notification.extras
        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val titleBig = extras?.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString()
        val body = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        val messaging = messagingTexts(extras)
        val text = NotificationScanText.collect(
            title = null,
            text = body,
            bigText = extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString(),
            subText = extras?.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString(),
            textLines = extras?.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.map { it.toString() }.orEmpty(),
            messagingTexts = messaging,
            ticker = sbn.notification.tickerText?.toString(),
            actionUris = actionUris(sbn),
        )
        val textHash = NotificationDedupe.textHash(title, text)
        val dedupe = NotificationDedupe.key(pkg, sbn.tag, sbn.id, textHash)
        val template = extras?.getString(Notification.EXTRA_TEMPLATE).orEmpty()
        val callStyle = VoipCallParser.isCallStyleTemplate(template)
        val callPerson = callPersonName(extras)
        val subText = extras?.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()
        val channelId = if (Build.VERSION.SDK_INT >= 26) sbn.notification.channelId else null
        val remoteText = RemoteViewText.collect(
            this,
            pkg,
            sbn.notification.contentView,
            sbn.notification.bigContentView,
            sbn.notification.headsUpContentView,
        )
        val facts = VoipNotificationFacts(
            packageName = pkg,
            channelId = channelId,
            category = sbn.notification.category,
            template = template,
            flags = sbn.notification.flags,
            title = title,
            text = body ?: text,
            subText = subText,
            callPerson = callPerson,
            people = peopleNames(extras),
            remoteText = remoteText.ifBlank { null },
            shortcutLabel = shortcutLabel(sbn),
            hasFullScreenIntent = sbn.notification.fullScreenIntent != null,
            ticker = sbn.notification.tickerText?.toString(),
            messagingTexts = messagingTexts(extras),
            callStyle = callStyle,
            ongoing = (sbn.notification.flags and Notification.FLAG_ONGOING_EVENT) != 0,
            titleBig = titleBig,
            conversationName = VoipConversationCache.latest(pkg),
            tag = sbn.tag,
            groupKey = sbn.groupKey ?: sbn.notification.group,
            hasAnswerIntent = extras?.containsKey("android.answerIntent") == true,
            hasDeclineIntent = extras?.containsKey("android.declineIntent") == true,
            callType = extras?.get("android.callType")?.toString(),
            isDm = extras?.getBoolean("isDM") == true || extras?.get("isDM")?.toString().equals("true", true),
            personUri = personUri(extras),
            username = extras?.getString("username"),
            jid = extras?.getString("jid") ?: extras?.getString("caller_jid") ?: extras?.getString("user_id"),
            hasHangUpIntent = extras?.containsKey("android.hangUpIntent") == true,
            showChronometer = extras?.getBoolean("android.showChronometer") == true,
        )
        if (VoipCallParser.isKnownPackage(pkg) && factsCall(facts).not()) {
            val conversation = extras?.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
                ?: messagingSenders(extras).firstOrNull()
                ?: title
            VoipConversationCache.remember(pkg, conversation)
        }
        val decision = VoipCallParser.decide(facts)
        val voip = decision.notice
        if (VoipCallParser.isKnownPackage(pkg) || VoipCallParser.isSystemDialer(pkg)) {
            VoipRingMonitor.noteVoipPackage(pkg)
            if (BuildConfig.DEBUG) {
                android.util.Log.i("PandoraVoip", debugLine(sbn, facts, remoteText, decision.reason, voip?.caller))
                VoipCallParser.callerCandidates(facts, voip?.app ?: VoipCallParser.appName(pkg).orEmpty()).forEach { (source, raw) ->
                    android.util.Log.i("PandoraVoip", "candidate pkg=$pkg source=$source value=${raw.orEmpty().take(80)}")
                }
            }
        }
        val statusBanner = CallStatusFilter.isStatusNotification(title, body ?: text, subText, callPerson)
        val app = PandoraApp.instance
        app.appScope.launch(com.squeezecoin.pandorashield.call.VoipCallSerial.dispatcher) {
          try {
            if (VoipCallParser.isSystemDialer(pkg) && voip == null) {
                // Dialer call UI is handled by call screening; still scan its text below.
            }
            if (voip != null) {
                val callKey = sbn.key ?: sbn.id.toString()
                VoipCallHandler.handle(this@LinkScannerService, callKey, voip)
                val stillRinging = facts.hasAnswerIntent || facts.hasDeclineIntent
                if (facts.showChronometer || (facts.hasHangUpIntent && !stillRinging)) {
                    VoipCallHandler.endRing(this@LinkScannerService, pkg, callKey)
                }
            }
            if (!NotificationScanText.shouldScan(pkg, packageName)) return@launch
            val settings = app.repo.settings.current()
            if (!settings.shieldEnabled) return@launch
            val combined = listOfNotNull(title, text).joinToString("\n")
            val links = com.squeezecoin.pandorashield.engine.Extractor.links(combined)
            val sender = title?.takeIf { it.isNotBlank() } ?: "Unknown sender"
            val appLabel = com.squeezecoin.pandorashield.data.HomeStats.labelForPackage(pkg)
            var worst = "No link found"
            if (settings.linkScanner) {
                links.forEach { link ->
                    val linkKey = NotificationDedupe.linkKey(pkg, sbn.tag, sbn.id, link.url)
                    if (app.repo.receiptsSeen(linkKey)) return@forEach
                    val pending = com.squeezecoin.pandorashield.engine.SiteReport(
                        url = link.url,
                        finalUrl = link.url,
                        host = link.host,
                        label = com.squeezecoin.pandorashield.engine.SiteLabel.NOT_VERIFIED,
                        checks = listOf(com.squeezecoin.pandorashield.engine.SiteCheck("queue", false, "Not verified yet")),
                        chain = listOf(link.url),
                    )
                    val pendingResult = app.repo.siteScanResult(pending, link, sender)
                    val receipt = app.repo.storeLinkScan(pendingResult, linkKey, pkg)
                    worst = pending.headline()
                    app.repo.verifySiteLater(link.url) { report ->
                        val result = app.repo.siteScanResult(report, link, sender)
                        app.repo.replaceLinkScan(receipt.receiptId, result, pkg)
                        android.util.Log.i("PandoraLink", "scanned app=$appLabel url=${link.url} verdict=${report.headline()}")
                        if (report.label != com.squeezecoin.pandorashield.engine.SiteLabel.LEGIT &&
                            report.label != com.squeezecoin.pandorashield.engine.SiteLabel.NOT_VERIFIED
                        ) {
                            AlertPoster.postLinkAlert(this@LinkScannerService, appLabel, sender, link.url, report.headline(), result.reason, receipt.receiptId)
                        }
                    }
                }
            }
            if (!app.repo.receiptsSeen(dedupe)) {
                app.repo.storeNotificationScan(pkg, sbn.postTime, title, text, links.map { it.url }, worst, dedupe)
            }
            if (statusBanner) return@launch
          } catch (error: Exception) {
            com.squeezecoin.pandorashield.engine.ShieldLog.e("Notification scan failed", error)
            if (voip != null) {
                AlertPoster.postVoipWarning(this@LinkScannerService, voip.app, voip.caller.ifBlank { VoipCallParser.UNKNOWN_CALLER }, null)
            }
          }
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        val pkg = sbn.packageName ?: return
        if (!VoipCallParser.isKnownPackage(pkg)) return
        val session = VoipRingSession.current(pkg) ?: return
        val key = sbn.key ?: sbn.id.toString()
        if (session.key == key || session.key == sbn.id.toString() || sbn.notification.category.equals("call", true)) {
            PandoraApp.instance.appScope.launch(com.squeezecoin.pandorashield.call.VoipCallSerial.dispatcher) {
                VoipCallHandler.endRing(this@LinkScannerService, pkg, session.key)
            }
        }
    }

    private fun actionUris(sbn: StatusBarNotification): List<String> {
        val out = mutableListOf<String>()
        sbn.notification.contentIntent?.let { intent ->
            runCatching {
                // PendingIntent does not expose its URI without sending it. Use extras that carry a URL.
            }
        }
        val extras = sbn.notification.extras
        listOf("url", "uri", "link", "android.intent.extra.TEXT").forEach { key ->
            extras?.getCharSequence(key)?.toString()?.takeIf { it.isNotBlank() }?.let { out += it }
        }
        sbn.notification.actions?.forEach { action ->
            action.title?.toString()?.takeIf { it.isNotBlank() }?.let { out += it }
            action.extras?.keySet()?.forEach { key ->
                action.extras?.get(key)?.toString()?.takeIf { it.contains("http") || it.contains('.') }?.let { out += it }
            }
        }
        return out
    }

    private fun factsCall(facts: VoipNotificationFacts): Boolean =
        VoipCallParser.decide(facts).notice != null

    private fun messagingSenders(extras: android.os.Bundle?): List<String> {
        val messages = extras?.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return emptyList()
        return messages.mapNotNull { item ->
            val bundle = item as? android.os.Bundle ?: return@mapNotNull null
            val sender = if (Build.VERSION.SDK_INT >= 28) {
                val person = if (Build.VERSION.SDK_INT >= 33) {
                    bundle.getParcelable("sender_person", Person::class.java)
                } else {
                    @Suppress("DEPRECATION") bundle.getParcelable("sender_person") as? Person
                }
                person?.name?.toString()
            } else {
                null
            }
            sender ?: bundle.getCharSequence("sender")?.toString()
        }
    }

    private fun debugLine(
        sbn: StatusBarNotification,
        facts: VoipNotificationFacts,
        remoteText: String,
        reason: String,
        caller: String?,
    ): String {
        val keys = sbn.notification.extras?.keySet()?.joinToString(",").orEmpty()
        val title = facts.title.orEmpty().take(80)
        val text = facts.text.orEmpty().take(80)
        return "notification pkg=${facts.packageName} channel=${facts.channelId} category=${facts.category} " +
            "template=${facts.template} flags=${facts.flags} fullScreen=${facts.hasFullScreenIntent} " +
            "contentView=${sbn.notification.contentView != null} remote=${remoteText.take(80)} " +
            "keys=$keys title=$title text=$text isDM=${facts.isDm} username=${facts.username} jid=${facts.jid} " +
            "personUri=${facts.personUri} decision=${caller ?: "none"} reason=$reason"
    }

    private fun personUri(extras: android.os.Bundle?): String? {
        if (extras == null) return null
        return try {
            val person = parcelPerson(extras, Notification.EXTRA_CALL_PERSON) ?: parcelPerson(extras, "android.callPerson")
            person?.uri?.takeIf { it.isNotBlank() }
                ?: peopleUris(extras).firstOrNull()
        } catch (_: Exception) {
            null
        }
    }

    private fun peopleUris(extras: android.os.Bundle): List<String> {
        if (Build.VERSION.SDK_INT < 28) return emptyList()
        val list = if (Build.VERSION.SDK_INT >= 33) {
            extras.getParcelableArrayList(Notification.EXTRA_PEOPLE_LIST, Person::class.java)
        } else {
            @Suppress("DEPRECATION") extras.getParcelableArrayList(Notification.EXTRA_PEOPLE_LIST)
        }
        return list?.mapNotNull { it?.uri?.takeIf { uri -> uri.isNotBlank() } }.orEmpty()
    }

    private fun callPersonName(extras: android.os.Bundle?): String? {
        if (extras == null) return null
        return try {
            val person = parcelPerson(extras, Notification.EXTRA_CALL_PERSON)
                ?: parcelPerson(extras, "android.callPerson")
            person?.name?.toString()?.takeIf { it.isNotBlank() }
                ?: person?.uri?.removePrefix("tel:")?.takeIf { it.isNotBlank() }
                ?: extras.getCharSequence("android.callPerson")?.toString()
                ?: extras.getString("username")
        } catch (error: Exception) {
            android.util.Log.i("PandoraVoip", "callPerson read failed ${error.javaClass.simpleName}")
            extras.getString("username")
        }
    }

    private fun peopleNames(extras: android.os.Bundle?): List<String> {
        if (extras == null) return emptyList()
        val out = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 28) {
            val list = if (Build.VERSION.SDK_INT >= 33) {
                extras.getParcelableArrayList(Notification.EXTRA_PEOPLE_LIST, Person::class.java)
            } else {
                @Suppress("DEPRECATION") extras.getParcelableArrayList(Notification.EXTRA_PEOPLE_LIST)
            }
            list?.forEach { person -> person?.name?.toString()?.takeIf { it.isNotBlank() }?.let { out += it } }
        }
        extras.getStringArray(Notification.EXTRA_PEOPLE)?.forEach { if (!it.isNullOrBlank()) out += it }
        return out
    }

    private fun messagingTexts(extras: android.os.Bundle?): List<String> {
        val messages = extras?.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return emptyList()
        return messages.mapNotNull { item ->
            val bundle = item as? android.os.Bundle ?: return@mapNotNull null
            bundle.getCharSequence("text")?.toString()
        }
    }

    private fun shortcutLabel(sbn: StatusBarNotification): String? {
        val id = if (Build.VERSION.SDK_INT >= 29) sbn.notification.shortcutId else null
        return VoipCallParser.shortcutCaller(id, null)
    }

    private fun parcelPerson(extras: android.os.Bundle, key: String): Person? {
        return if (Build.VERSION.SDK_INT >= 33) {
            extras.getParcelable(key, Person::class.java)
        } else if (Build.VERSION.SDK_INT >= 28) {
            @Suppress("DEPRECATION") extras.getParcelable(key) as? Person
        } else {
            null
        }
    }
}
