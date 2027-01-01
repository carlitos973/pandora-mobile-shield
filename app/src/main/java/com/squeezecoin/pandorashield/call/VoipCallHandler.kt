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

object VoipCallHandler {
    suspend fun handle(context: Context, key: String, notice: VoipCallNotice) {
        if (VoipCallParser.isSystemDialer(notice.packageName)) return
        if (CallStatusFilter.isStatusCallRow(notice.caller) || CallStatusFilter.isStatusText(notice.caller)) return
        VoipRingMonitor.noteParsedCall()
        try {
            decideAndAlert(context, key, notice)
        } catch (error: Exception) {
            android.util.Log.i(
                "PandoraVoip",
                "decision pkg=${notice.packageName} callerType=unknown caller=${notice.caller} decision=Not trusted match=${ContactResolver.NONE}",
            )
            com.squeezecoin.pandorashield.engine.ShieldLog.e("VoIP call handling failed", error)
            val session = VoipRingSession.open(notice.packageName, key, notice.caller, notice.missed)
            AlertPoster.postVoipWarning(context, notice.app, notice.caller.ifBlank { VoipCallParser.UNKNOWN_CALLER }, null, session.alertId)
        }
    }

    fun endRing(context: Context, packageName: String, key: String?) {
        val session = VoipRingSession.current(packageName) ?: return
        if (key != null && session.key != key && !key.startsWith(session.key)) {
            // A different notification from the same package ended; still close the live ring alert.
        }
        android.util.Log.i("PandoraVoip", "ring ended pkg=$packageName key=$key alert=${session.alertId}")
        AlertPoster.cancel(context, session.alertId)
        VoipWarningOverlay.dismiss()
        VoipRingSession.close(packageName)
        VoipRingMonitor.noteRingEnded()
    }

    private suspend fun decideAndAlert(context: Context, key: String, raw: VoipCallNotice) {
        val appLabel = raw.app
        val cleaned = VoipCallParser.usableCaller(raw.caller, appLabel)
            ?: raw.caller.takeUnless { VoipCallParser.weakCaller(it, appLabel) }
            ?: VoipCallParser.UNKNOWN_CALLER
        val notice = raw.copy(caller = cleaned)
        if (CallStatusFilter.isStatusCallRow(notice.caller)) return
        val live = VoipRingSession.current(notice.packageName)
        if (live != null && (live.key != key || live.missed)) {
            endRing(context, notice.packageName, live.key)
        }
        val ended = VoipRingSession.ended(notice.packageName)
        if (notice.missed && live == null && ended != null && ended.key == key) {
            android.util.Log.i("PandoraVoip", "missed already closed pkg=${notice.packageName} key=$key")
            return
        }
        val existing = VoipRingSession.current(notice.packageName)?.takeIf { it.key == key && !it.missed }
        val session = existing ?: VoipRingSession.open(notice.packageName, key, notice.caller, notice.missed)
        val better = existing == null || VoipRingSession.betterName(existing.caller, notice.caller, notice.packageName)
        if (existing != null && !better && existing.receiptId != null && existing.missed == notice.missed && existing.key == key) {
            android.util.Log.i("PandoraVoip", "ring session pkg=${notice.packageName} keep caller=${existing.caller}")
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
        )
        val alertName = friend.displayName
        val inContacts = friend.trusted
        if (!settings.shieldEnabled || !settings.callScreen || !settings.voipWarnings) {
            android.util.Log.i("PandoraVoip", "skip pkg=${notice.packageName} shield=${settings.shieldEnabled} calls=${settings.callScreen} voip=${settings.voipWarnings}")
            postAlert(context, notice, alertName, trusted = false, receiptId = null, alertId = session.alertId)
            return
        }
        val contactNumbers = contacts.flatMap { it.numbers }
        val subject = friend.displayName.ifBlank { notice.number ?: notice.caller }
        val decision = CallRules.decide(
            number = notice.number ?: if (VoipCallParser.weakCaller(notice.caller, notice.app)) "unknown" else notice.caller,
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
        val matchReason = when {
            friend.reason == ContactResolver.BY_NAME ->
                "Matched by display name only. VoIP apps do not expose verified numbers to notification listeners."
            else -> friend.reason
        }
        val reason = buildString {
            append("${notice.app} call from ${notice.caller}")
            notice.number?.let { append(" ($it)") }
            append(". ")
            append(matchReason)
            append(". ")
            append(decision.reason)
            append(" Pandora cannot block ${notice.app} calls. ")
            append(CallRules.OTP_WARNING)
        }
        val result = ScanResult(
            kind = ScanKind.CALL,
            subject = subject,
            gate = gate,
            headline = if (notice.packageName == "com.discord" && friend.trusted) {
                "Trusted · Discord friend · $alertName"
            } else if (gate.name == "PASS") {
                "VoIP call noted"
            } else {
                "VoIP call warning"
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
                app.repo.storeCall(
                    result,
                    sourceKind = "VOIP_CALL",
                    dedupeKey = listOf(notice.packageName, session.alertId.toString(), gate.name).joinToString("|"),
                    packageName = notice.packageName,
                )
            }
        } catch (error: Exception) {
            com.squeezecoin.pandorashield.engine.ShieldLog.e("VoIP receipt store failed", error)
            null
        }
        VoipRingSession.update(session, alertName, receipt?.receiptId, notice.missed)
        if (notice.missed) VoipRingSession.close(notice.packageName)
        val decisionLabel = if (inContacts && gate.name != "BLOCK") "Trusted" else "Not trusted"
        android.util.Log.i(
            "PandoraVoip",
            "decision pkg=${notice.packageName} callerType=${callerType(notice)} caller=${notice.caller} decision=$decisionLabel match=$matchReason alert=${session.alertId} missed=${notice.missed}",
        )
        val quietDiscordFriend = notice.packageName == "com.discord" && friend.trusted && notice.isDm
        if (quietDiscordFriend) {
            android.util.Log.i("PandoraVoip", "quiet discord friend pkg=${notice.packageName} caller=$alertName missed=${notice.missed}")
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
            notice.missed -> AlertPoster.postVoipMissed(context, notice.app, alertName, receiptId, alertId, notice.packageName)
            else -> AlertPoster.postVoipWarning(context, notice.app, alertName, receiptId, alertId, notice.packageName)
        }
    }

    private fun callerType(notice: VoipCallNotice): String =
        if (CallRules.looksLikePhone(notice.caller) || CallRules.looksLikePhone(notice.number)) "number" else "name"
}
