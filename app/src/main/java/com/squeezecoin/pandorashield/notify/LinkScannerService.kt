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
import java.util.concurrent.ConcurrentHashMap

/**
 * Logs every notification and scans links, contract addresses, and VoIP calls.
 * Does not request READ_SMS. VoIP calls are warn-only.
 */
class LinkScannerService : NotificationListenerService() {
    private val bindSeen = ConcurrentHashMap<String, Long>()

    override fun onListenerConnected() {
        VoipRingMonitor.start(this)
        com.squeezecoin.pandorashield.engine.PandoraLog.i("PandoraVoip", "listener connected, scanning active notifications")
        try {
            activeNotifications?.forEach { sbn ->
                if (sbn.packageName == packageName) return@forEach
                val key = sbn.key ?: "${sbn.packageName}|${sbn.id}"
                bindSeen[key] = sbn.postTime
                handlePosted(sbn, silent = true)
            }
        } catch (error: Exception) {
            com.squeezecoin.pandorashield.engine.PandoraLog.i("PandoraVoip", "active notification scan failed ${error.javaClass.simpleName}")
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        val pkg = sbn.packageName ?: return
        val category = sbn.notification.category
        val dialerCall = VoipCallParser.isSystemDialer(pkg) &&
            (category.equals(Notification.CATEGORY_CALL, true) || sbn.notification.flags and Notification.FLAG_ONGOING_EVENT != 0)
        if (dialerCall) {
            com.squeezecoin.pandorashield.call.CallAlertOverlay.dismiss()
        }
        if (!VoipCallParser.isKnownPackage(pkg)) return
        val key = sbn.key ?: sbn.id.toString()
        val pendingMissed = com.squeezecoin.pandorashield.call.ActiveVoipRings.onRemoved(pkg, key)
        val session = VoipRingSession.current(pkg)
        if (session != null && (session.key == key || session.key == sbn.id.toString() || category.equals("call", true))) {
            PandoraApp.instance.appScope.launch(com.squeezecoin.pandorashield.call.VoipCallSerial.dispatcher) {
                VoipCallHandler.endRing(
                    this@LinkScannerService,
                    pkg,
                    session.key,
                    com.squeezecoin.pandorashield.call.VoipRingLifecycle.REMOVED,
                )
                if (pendingMissed != null) {
                    VoipCallHandler.handle(this@LinkScannerService, "missed|$pkg|$key", pendingMissed)
                }
            }
        } else if (pendingMissed != null) {
            PandoraApp.instance.appScope.launch(com.squeezecoin.pandorashield.call.VoipCallSerial.dispatcher) {
                VoipCallHandler.handle(this@LinkScannerService, "missed|$pkg|$key", pendingMissed)
            }
        } else {
            com.squeezecoin.pandorashield.call.CallAlertOverlay.dismiss()
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val pkg = sbn.packageName ?: return
        val tag = sbn.tag
        val category = sbn.notification.category
        if (VoipCallParser.isCallPosted(category, tag)) {
            com.squeezecoin.pandorashield.engine.PandoraLog.i(
                "PandoraVoip",
                "posted pkg=$pkg tag=$tag id=${sbn.id} category=$category group=${sbn.groupKey} key=${sbn.key}",
            )
        }
        if (pkg == packageName) return
        try {
            val key = sbn.key ?: "${sbn.packageName}|${sbn.id}"
            val silent = ListenerBindGate.silent(
                fromActiveDump = false,
                seenKey = key.takeIf { bindSeen.containsKey(it) },
                seenPostTime = bindSeen[key],
                key = key,
                postTime = sbn.postTime,
            )
            handlePosted(sbn, silent = silent)
        } catch (error: Exception) {
            com.squeezecoin.pandorashield.engine.PandoraLog.i("PandoraVoip", "posted handler failed pkg=$pkg tag=$tag ${error.javaClass.simpleName}: ${error.message}")
        }
    }

    private fun handlePosted(sbn: StatusBarNotification, silent: Boolean = false) {
        val pkg = sbn.packageName ?: return
        val extras = sbn.notification.extras
        val title = extraText(extras, Notification.EXTRA_TITLE)
        val titleBig = extraText(extras, Notification.EXTRA_TITLE_BIG)
        val body = extraText(extras, Notification.EXTRA_TEXT)
        val messaging = messagingTexts(extras)
        val text = NotificationScanText.collect(
            title = title,
            text = body,
            bigText = extraText(extras, Notification.EXTRA_BIG_TEXT),
            subText = extraText(extras, Notification.EXTRA_SUB_TEXT),
            textLines = extras?.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.mapNotNull { it?.toString() }.orEmpty(),
            messagingTexts = messaging,
            ticker = sbn.notification.tickerText?.toString(),
            actionUris = actionUris(sbn),
        )
        val textHash = NotificationDedupe.textHash(title, text)
        val dedupe = NotificationDedupe.key(pkg, sbn.tag, sbn.id, textHash)
        val bindDedupe = NotificationDedupe.bindKey(sbn.key ?: "${pkg}|${sbn.id}", sbn.postTime)
        val template = NotificationExtras.text(NotificationExtras.raw(extras, Notification.EXTRA_TEMPLATE)).orEmpty()
        val callStyle = VoipCallParser.isCallStyleTemplate(template)
        val callPerson = callPersonName(extras)
        val subText = extras?.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()
        val channelId = if (Build.VERSION.SDK_INT >= 26) sbn.notification.channelId else null
        val remoteText = RemoteViewText.collect(this, pkg, *customRemoteViews(sbn.notification))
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
            conversationName = null,
            tag = sbn.tag,
            groupKey = sbn.groupKey ?: sbn.notification.group,
            hasAnswerIntent = extras?.containsKey("android.answerIntent") == true,
            hasDeclineIntent = extras?.containsKey("android.declineIntent") == true,
            callType = extraText(extras, "android.callType"),
            isDm = NotificationExtras.raw(extras, "isDM") == true || extraText(extras, "isDM").equals("true", true),
            personUri = personUri(extras),
            username = extras?.getString("username"),
            jid = extras?.getString("jid") ?: extras?.getString("caller_jid") ?: extras?.getString("user_id"),
            hasHangUpIntent = extras?.containsKey("android.hangUpIntent") == true,
            showChronometer = NotificationExtras.raw(extras, "android.showChronometer") == true,
        )
        if (VoipCallParser.isKnownPackage(pkg) && factsCall(facts).not()) {
            val conversation = extras?.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
                ?: messagingSenders(extras).firstOrNull()
                ?: title
            VoipConversationCache.remember(pkg, conversation)
            val messaging = extras?.getCharSequence(Notification.EXTRA_TEMPLATE)?.toString().orEmpty().contains("MessagingStyle")
            if (messaging) {
                com.squeezecoin.pandorashield.call.KnownDmPartners.remember(
                    this,
                    pkg,
                    conversation,
                    extras?.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString(),
                    messagingSenders(extras).firstOrNull(),
                    if (Build.VERSION.SDK_INT >= 29) sbn.notification.shortcutId else null,
                    personUri(extras),
                )
            }
        }
        val decision = VoipCallParser.decide(facts)
        val voip = decision.notice
        if (VoipCallParser.isKnownPackage(pkg) || VoipCallParser.isSystemDialer(pkg)) {
            VoipRingMonitor.noteVoipPackage(pkg)
            if (BuildConfig.DEBUG) {
                com.squeezecoin.pandorashield.engine.PandoraLog.i("PandoraVoip", debugLine(sbn, facts, remoteText, decision.reason, voip?.caller))
                VoipCallParser.callerCandidates(facts, voip?.app ?: VoipCallParser.appName(pkg).orEmpty()).forEach { (source, raw) ->
                    com.squeezecoin.pandorashield.engine.PandoraLog.i("PandoraVoip", "candidate pkg=$pkg source=$source value=${raw.orEmpty().take(80)}")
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
            if (VoipCallParser.isSystemDialer(pkg)) {
                val answered = facts.showChronometer ||
                    (facts.ongoing && !facts.hasAnswerIntent && !facts.hasDeclineIntent)
                if (answered) com.squeezecoin.pandorashield.call.CallAlertOverlay.dismiss()
            }
            if (voip != null && ListenerBindGate.storeCallRow(silent)) {
                val callKey = sbn.key ?: sbn.id.toString()
                val shape = com.squeezecoin.pandorashield.call.VoipRingLifecycle.Shape(
                    callStyle = facts.callStyle,
                    fullScreen = facts.hasFullScreenIntent,
                    flags = facts.flags,
                    title = facts.title,
                    text = facts.text,
                    hasAnswerIntent = facts.hasAnswerIntent,
                    hasDeclineIntent = facts.hasDeclineIntent,
                    showChronometer = facts.showChronometer,
                    category = facts.category,
                )
                val rings = com.squeezecoin.pandorashield.call.ActiveVoipRings
                val lifecycle = com.squeezecoin.pandorashield.call.VoipRingLifecycle
                if (rings.alreadyEnded(pkg, callKey) && lifecycle.isRinging(shape)) {
                    com.squeezecoin.pandorashield.engine.PandoraLog.i(
                        "PandoraVoip",
                        "ignore stale ring pkg=$pkg key=$callKey after ring already ended",
                    )
                } else {
                    val sameRingUpdate = rings.isRinging(pkg) && VoipRingSession.current(pkg)?.key == callKey
                    val endReason = if (sameRingUpdate) lifecycle.updateEndReason(rings.previousShape(pkg), shape) else null
                    if (endReason != null) {
                        if (endReason == lifecycle.ANSWERED) rings.noteAnswered(pkg)
                        val pending = rings.end(pkg, endReason)
                        VoipCallHandler.endRing(this@LinkScannerService, pkg, callKey, endReason)
                        val missedNotice = pending ?: voip.takeIf { it.missed && endReason != lifecycle.ANSWERED }
                        if (missedNotice != null) {
                            VoipCallHandler.handle(this@LinkScannerService, "missed|$pkg|$callKey", missedNotice.copy(missed = true))
                        }
                    } else {
                        val ringingNow = !voip.missed && lifecycle.isRinging(shape)
                        if (ringingNow) {
                            rings.noteRinging(pkg, callKey, voip.caller, shape)
                            VoipRingMonitor.armCap(this@LinkScannerService, pkg, callKey)
                        }
                        if (voip.missed && rings.holdMissedIfRinging(pkg, voip)) {
                            com.squeezecoin.pandorashield.engine.PandoraLog.i(
                                "PandoraVoip",
                                "hold missed pkg=$pkg caller=${voip.caller} while ring notification active",
                            )
                        } else {
                            VoipCallHandler.handle(this@LinkScannerService, callKey, voip)
                        }
                    }
                }
            } else if (voip != null && silent) {
                com.squeezecoin.pandorashield.engine.PandoraLog.i(
                    "PandoraVoip",
                    "silent bind pkg=$pkg key=${sbn.key} postTime=${sbn.postTime} skip call row and alert",
                )
            }
            if (!NotificationScanText.shouldScan(pkg, packageName)) return@launch
            val settings = app.repo.settings.current()
            if (!settings.shieldEnabled) return@launch
            val links = com.squeezecoin.pandorashield.engine.Extractor.links(text)
            val sender = title?.takeIf { it.isNotBlank() } ?: "Unknown sender"
            val appLabel = com.squeezecoin.pandorashield.data.HomeStats.labelForPackage(pkg)
            var worst = "No link found"
            val already = ListenerBindGate.alreadyRecorded(
                seenLive = app.repo.receiptsSeen(dedupe),
                seenBind = app.repo.receiptsSeen(bindDedupe),
            )
            if (settings.linkScanner && settings.caCheck && !silent) {
                com.squeezecoin.pandorashield.engine.Extractor.solanaAddresses(text).forEach { mint ->
                    val caKey = NotificationDedupe.linkKey(pkg, sbn.tag, sbn.id, mint)
                    if (!app.repo.receiptsSeen(caKey)) {
                        app.repo.scanAndStore(mint, com.squeezecoin.pandorashield.engine.ScanKind.CA, sourceKind = "NOTIFY_CA", dedupeKey = caKey, packageName = pkg)
                    }
                }
            }
            if (settings.linkScanner && !silent) {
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
                        com.squeezecoin.pandorashield.engine.PandoraLog.i("PandoraLink", "scanned app=$appLabel url=${link.url} verdict=${report.headline()}")
                        if (ListenerBindGate.raiseAlert(silent) &&
                            (result.gate == com.squeezecoin.pandorashield.engine.GateVerdict.HOLD ||
                                result.gate == com.squeezecoin.pandorashield.engine.GateVerdict.BLOCK)
                        ) {
                            AlertPoster.postLinkAlert(this@LinkScannerService, appLabel, sender, link.url, report.headline(), result.reason, receipt.receiptId)
                        }
                    }
                }
            }
            if (!already) {
                val storeKey = if (silent) bindDedupe else dedupe
                app.repo.storeNotificationScan(pkg, sbn.postTime, title, text, links.map { it.url }, worst, storeKey)
            }
            if (statusBanner) return@launch
          } catch (error: Exception) {
            com.squeezecoin.pandorashield.engine.ShieldLog.e("Notification scan failed", error)
            if (voip != null && ListenerBindGate.raiseAlert(silent)) {
                AlertPoster.postVoipWarning(this@LinkScannerService, voip.app, voip.caller.ifBlank { VoipCallParser.UNKNOWN_CALLER }, null)
            }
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
                extraText(action.extras, key)?.takeIf { it.contains("http") || it.contains('.') }?.let { out += it }
            }
        }
        return out
    }

    private fun factsCall(facts: VoipNotificationFacts): Boolean =
        VoipCallParser.decide(facts).notice != null

    private fun messagingSenders(extras: android.os.Bundle?): List<String> {
        val messages = parcelableBundles(extras, Notification.EXTRA_MESSAGES)
        return messages.mapNotNull { bundle ->
            val sender = parcelPerson(bundle, "sender_person")?.name?.toString()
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
            "contentView=${customRemoteViews(sbn.notification).any { it != null }} remote=${remoteText.take(80)} " +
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
        return peopleList(extras).mapNotNull { it.uri?.takeIf { uri -> uri.isNotBlank() } }
    }

    private fun callPersonName(extras: android.os.Bundle?): String? {
        if (extras == null) return null
        return try {
            val person = parcelPerson(extras, Notification.EXTRA_CALL_PERSON)
                ?: parcelPerson(extras, "android.callPerson")
            person?.name?.toString()?.takeIf { it.isNotBlank() }
                ?: person?.uri?.removePrefix("tel:")?.takeIf { it.isNotBlank() }
                ?: extras.getCharSequence("android.callPerson")?.toString()
                ?: NotificationExtras.text(NotificationExtras.raw(extras, "username"))
        } catch (error: Exception) {
            com.squeezecoin.pandorashield.engine.PandoraLog.i("PandoraVoip", "callPerson read failed ${error.javaClass.simpleName}")
            NotificationExtras.text(NotificationExtras.raw(extras, "username"))
        }
    }

    private fun peopleNames(extras: android.os.Bundle?): List<String> {
        if (extras == null) return emptyList()
        val out = mutableListOf<String>()
        peopleList(extras).forEach { person -> person.name?.toString()?.takeIf { it.isNotBlank() }?.let { out += it } }
        return out
    }

    private fun messagingTexts(extras: android.os.Bundle?): List<String> {
        return parcelableBundles(extras, Notification.EXTRA_MESSAGES).mapNotNull { bundle ->
            bundle.getCharSequence("text")?.toString()
        }
    }

    private fun parcelableBundles(extras: android.os.Bundle?, key: String): List<android.os.Bundle> {
        if (extras == null) return emptyList()
        val array = if (Build.VERSION.SDK_INT >= 33) {
            extras.getParcelableArray(key, android.os.Bundle::class.java)
        } else {
            @Suppress("DEPRECATION") extras.getParcelableArray(key)
        } ?: return emptyList()
        return array.mapNotNull { it as? android.os.Bundle }
    }

    private fun peopleList(extras: android.os.Bundle): List<Person> {
        val list = if (Build.VERSION.SDK_INT >= 33) {
            extras.getParcelableArrayList(Notification.EXTRA_PEOPLE_LIST, Person::class.java)
        } else {
            @Suppress("DEPRECATION") extras.getParcelableArrayList(Notification.EXTRA_PEOPLE_LIST)
        }
        return list?.filterIsInstance<Person>().orEmpty()
    }

    private fun extraText(extras: android.os.Bundle?, key: String): String? {
        if (extras == null || !extras.containsKey(key)) return null
        return NotificationExtras.text(NotificationExtras.raw(extras, key))
    }

    /**
     * Custom call layouts still live on the deprecated RemoteViews fields.
     * Read them only on API 29+, which is the app minimum, and keep the
     * deprecated field access in this one helper.
     */
    @Suppress("DEPRECATION")
    private fun customRemoteViews(notification: Notification): Array<android.widget.RemoteViews?> {
        if (Build.VERSION.SDK_INT < 29) return emptyArray()
        return arrayOf(notification.contentView, notification.bigContentView, notification.headsUpContentView)
    }

    private fun shortcutLabel(sbn: StatusBarNotification): String? {
        val id = if (Build.VERSION.SDK_INT >= 29) sbn.notification.shortcutId else null
        return VoipCallParser.shortcutCaller(id, null)
    }

    private fun parcelPerson(extras: android.os.Bundle, key: String): Person? {
        return if (Build.VERSION.SDK_INT >= 33) {
            extras.getParcelable(key, Person::class.java)
        } else {
            @Suppress("DEPRECATION") extras.getParcelable(key) as? Person
        }
    }
}
