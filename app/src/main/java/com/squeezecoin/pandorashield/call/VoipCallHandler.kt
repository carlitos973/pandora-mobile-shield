package com.squeezecoin.pandorashield.call

import android.content.Context
import android.os.Build
import com.squeezecoin.pandorashield.PandoraApp
import com.squeezecoin.pandorashield.engine.CallRules
import com.squeezecoin.pandorashield.engine.Flag
import com.squeezecoin.pandorashield.engine.ScanKind
import com.squeezecoin.pandorashield.engine.ScanResult
import com.squeezecoin.pandorashield.engine.VerdictMapper
import com.squeezecoin.pandorashield.notify.AlertPoster
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

object VoipCallHandler {
    private val locks = ConcurrentHashMap<String, Mutex>()

    suspend fun handle(context: Context, key: String, notice: VoipCallNotice) {
        if (VoipCallParser.isSystemDialer(notice.packageName)) return
        if (CallStatusFilter.isStatusCallRow(notice.caller) || CallStatusFilter.isStatusText(notice.caller)) return
        if (VoipCallParser.isChatSummaryText(notice.caller)) return
        VoipRingMonitor.noteParsedCall()
        val mutex = locks.getOrPut(notice.packageName) { Mutex() }
        mutex.withLock {
            try {
                decideAndAlert(context, key, notice)
            } catch (error: Exception) {
                fail(context, key, notice, error)
            }
        }
    }

    private fun fail(context: Context, key: String, notice: VoipCallNotice, error: Exception) {
        com.squeezecoin.pandorashield.engine.PandoraLog.i(
            "PandoraVoip",
            "decision pkg=${notice.packageName} callerType=unknown caller=${notice.caller} decision=Not trusted match=${ContactResolver.NONE}",
        )
        com.squeezecoin.pandorashield.engine.ShieldLog.e("VoIP call handling failed", error)
        val session = VoipRingSession.open(notice.packageName, key, notice.caller, notice.missed)
        AlertPoster.postVoipWarning(context, notice.app, notice.caller.ifBlank { VoipCallParser.UNKNOWN_CALLER }, null, session.alertId)
    }

    suspend fun endRing(context: Context, packageName: String, key: String?, reason: String = VoipRingLifecycle.REMOVED) {
        val mutex = locks.getOrPut(packageName) { Mutex() }
        mutex.withLock { endRingLocked(context, packageName, key, reason) }
    }

    private fun endRingLocked(context: Context, packageName: String, key: String?, reason: String) {
        val session = VoipRingSession.current(packageName) ?: return
        if (key != null && session.key != key && !key.startsWith(session.key)) {
            // A different notification from the same package ended; still close the live ring alert.
        }
        com.squeezecoin.pandorashield.engine.PandoraLog.i(
            "PandoraVoip",
            "ring ended pkg=$packageName key=$key alert=${session.alertId} reason=$reason",
        )
        AlertPoster.cancel(context, session.alertId)
        VoipWarningOverlay.dismiss()
        CallAlertOverlay.dismiss()
        VoipRingSession.close(packageName)
        VoipRingMonitor.noteRingEnded()
    }

    private suspend fun decideAndAlert(context: Context, key: String, raw: VoipCallNotice) {
        val appLabel = raw.app
        val cleaned = VoipCallParser.usableCaller(raw.caller, appLabel)
            ?: raw.caller.takeUnless { VoipCallParser.weakCaller(it, appLabel) }
            ?: VoipCallParser.UNKNOWN_CALLER
        var notice = raw.copy(caller = cleaned)
        if (CallStatusFilter.isStatusCallRow(notice.caller) || VoipCallParser.isChatSummaryText(notice.caller)) return
        val before = VoipRingSession.current(notice.packageName)
        val accepted = VoipRingSession.accept(notice.packageName, key, notice.caller, notice.missed)
        val session = accepted.state
        if (accepted.created && before != null && before.alertId != session.alertId) {
            AlertPoster.cancel(context, before.alertId)
        }
        if (notice.missed && VoipCallParser.weakCaller(notice.caller, notice.app) &&
            !VoipCallParser.weakCaller(session.caller, notice.app)
        ) {
            notice = notice.copy(caller = session.caller)
        }
        val existing = if (accepted.created) null else session
        val better = existing == null || VoipRingSession.betterName(existing.caller, notice.caller, notice.packageName)
        if (existing != null && existing.receiptId != null && existing.missed && notice.missed && !better) {
            com.squeezecoin.pandorashield.engine.PandoraLog.i("PandoraVoip", "missed session pkg=${notice.packageName} keep alert=${existing.alertId} caller=${existing.caller}")
            return
        }
        if (existing != null && !better && existing.receiptId != null && existing.missed == notice.missed && existing.key == key) {
            com.squeezecoin.pandorashield.engine.PandoraLog.i("PandoraVoip", "ring session pkg=${notice.packageName} keep caller=${existing.caller}")
            return
        }
        val app = PandoraApp.instance
        val settings = app.repo.settings.current()
        var contacts = ContactNameCache.ensureLoaded(context)
        if (settings.matchVoipNames) {
            val preview = ContactResolver.resolve(notice.caller, notice.number, contacts)
            if (!preview.matched) {
                ContactNameCache.refresh(context)
                contacts = ContactNameCache.snapshot()
            }
        }
        val trustedList = app.repo.settings.trustedCallers()
        val lookupName = SyncedAppContacts.lookupUri(context, notice.personUri)
        val syncedName = SyncedAppContacts.match(context, notice.packageName, notice.caller)
        val knownPartner = KnownDmPartners.known(context, notice.packageName, notice.caller, notice.personUri)
        val friend = VoipFriendTrust.decide(
            packageName = notice.packageName,
            app = notice.app,
            caller = notice.caller,
            number = notice.number,
            personUri = notice.personUri,
            isDm = notice.isDm,
            contacts = contacts,
            trustedCallers = trustedList,
            notificationText = listOfNotNull(notice.caller, notice.number).joinToString(" "),
            phoneLookupName = lookupName,
            syncedContactName = syncedName,
            knownDmPartner = knownPartner,
        )
        val alertName = friend.displayName
        val inContacts = friend.trusted
        if (!settings.shieldEnabled || !settings.callScreen || !settings.voipWarnings) {
            com.squeezecoin.pandorashield.engine.PandoraLog.i("PandoraVoip", "skip pkg=${notice.packageName} shield=${settings.shieldEnabled} calls=${settings.callScreen} voip=${settings.voipWarnings}")
            postAlert(context, notice, alertName, trusted = false, receiptId = null, alertId = session.alertId)
            return
        }
        val contactNumbers = contacts.flatMap { it.numbers }
        val subject = friend.displayName.ifBlank { notice.number ?: notice.caller }
        val decision = CallRules.decide(
            number = VoipCallCopy.decisionNumber(notice.caller, notice.number, notice.app),
            verificationStatus = null,
            sdkInt = Build.VERSION.SDK_INT,
            userBlocklist = app.repo.blockNumbers(),
            userAllowlist = app.repo.allowNumbers(),
            contacts = contactNumbers,
            filterNonContacts = settings.filterNonContacts,
            silenceUnknown = settings.silenceUnknown,
        )
        val gate = when {
            decision.gate.name == "BLOCK" -> decision.gate
            friend.trusted -> com.squeezecoin.pandorashield.engine.GateVerdict.PASS
            else -> com.squeezecoin.pandorashield.engine.GateVerdict.HOLD
        }
        val matchReason = com.squeezecoin.pandorashield.data.HomeStats.matchSource(friend.reason)
        val nameCaveat = if (matchReason == "Contact name match") {
            " Matched by display name only. VoIP apps do not expose verified numbers to notification listeners."
        } else {
            ""
        }
        val reason = VoipCallCopy.reason(
            app = notice.app,
            caller = notice.caller,
            number = notice.number,
            matched = friend.trusted,
            matchReason = matchReason,
            nameCaveat = nameCaveat,
        )
        val result = ScanResult(
            kind = ScanKind.CALL,
            subject = subject,
            gate = gate,
            headline = when {
                notice.missed && notice.packageName == "com.discord" && friend.trusted ->
                    "Trusted · Discord friend · $alertName"
                notice.missed -> CallAlert.missedLabel(notice.app, alertName)
                notice.packageName == "com.discord" && friend.trusted ->
                    "Trusted · Discord friend · $alertName"
                gate.name == "PASS" -> "VoIP call noted"
                else -> "VoIP call warning"
            },
            pandoraVerdict = VerdictMapper.pandoraFromGate(gate),
            reason = reason,
            nextStep = "Pandora cannot answer or block this app call. Decide before you pick up.",
            flags = listOf(Flag(if (gate.name == "BLOCK") "red" else "amber", "voip_call", reason, notice.app)),
        )
        val receipt = try {
            val currentId = session.receiptId
            if (currentId != null) {
                app.repo.updateCall(currentId, result, notice.packageName)
            } else {
                val sessionId = CallSessionIds.next(context)
                app.repo.storeCall(
                    result,
                    sourceKind = "VOIP_CALL",
                    dedupeKey = listOf(
                        "VOIP",
                        sessionId.toString(),
                        notice.packageName,
                        key,
                        session.startedAt.toString(),
                    ).joinToString("|"),
                    packageName = notice.packageName,
                    createdAt = session.startedAt,
                    sessionId = sessionId,
                )
            }
        } catch (error: Exception) {
            com.squeezecoin.pandorashield.engine.ShieldLog.e("VoIP receipt store failed", error)
            null
        }
        VoipRingSession.update(session, alertName, receipt?.receiptId, notice.missed)
        val decisionLabel = if (inContacts && gate.name != "BLOCK") "Trusted" else "Not trusted"
        com.squeezecoin.pandorashield.engine.PandoraLog.i(
            "PandoraVoip",
            "decision pkg=${notice.packageName} callerType=${callerType(notice)} caller=${notice.caller} decision=$decisionLabel match=${friend.reason} alert=${session.alertId} missed=${notice.missed}",
        )
        val quietDiscordFriend = notice.packageName == "com.discord" && friend.trusted && notice.isDm
        if (quietDiscordFriend) {
            com.squeezecoin.pandorashield.engine.PandoraLog.i("PandoraVoip", "quiet discord friend pkg=${notice.packageName} caller=$alertName missed=${notice.missed}")
        } else {
            postAlert(context, notice, alertName, inContacts && gate.name != "BLOCK", receipt?.receiptId, session.alertId, friend.reason)
        }
    }

    private fun postAlert(
        context: Context,
        notice: VoipCallNotice,
        alertName: String,
        trusted: Boolean,
        receiptId: String?,
        alertId: Int,
        reason: String = "",
    ) {
        when {
            trusted -> AlertPoster.postVoipTrusted(
                context,
                notice.app,
                alertName,
                notice.missed,
                receiptId,
                alertId,
                notice.packageName,
                VoipFriendTrust.scopeLabel(reason),
            )
            notice.missed -> {
                CallAlertOverlay.dismiss()
                AlertPoster.postVoipMissed(context, notice.app, alertName, receiptId, alertId, notice.packageName)
            }
            else -> {
                AlertPoster.postVoipWarning(context, notice.app, alertName, receiptId, alertId, notice.packageName)
                CallAlertOverlay.show(
                    context.applicationContext,
                    trusted = false,
                    body = CallAlert.voipBody(notice.app, alertName),
                    receiptId = receiptId,
                )
            }
        }
    }

    private fun callerType(notice: VoipCallNotice): String =
        if (CallRules.looksLikePhone(notice.caller) || CallRules.looksLikePhone(notice.number)) "number" else "name"
}
