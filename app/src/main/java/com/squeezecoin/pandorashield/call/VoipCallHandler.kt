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
import java.util.concurrent.ConcurrentHashMap

object VoipCallHandler {
    private val seen = ConcurrentHashMap.newKeySet<String>()

    suspend fun handle(context: Context, key: String, notice: VoipCallNotice) {
        if (VoipCallParser.isSystemDialer(notice.packageName)) return
        if (CallStatusFilter.isStatusCallRow(notice.caller) || CallStatusFilter.isStatusText(notice.caller)) return
        if (!seen.add(key)) return
        VoipRingMonitor.noteParsedCall()
        try {
            decideAndAlert(context, key, notice)
        } catch (error: Exception) {
            seen.remove(key)
            android.util.Log.i(
                "PandoraVoip",
                "decision pkg=${notice.packageName} callerType=unknown caller=${notice.caller} decision=Not trusted match=${ContactResolver.NONE}",
            )
            com.squeezecoin.pandorashield.engine.ShieldLog.e("VoIP call handling failed", error)
            AlertPoster.postVoipWarning(context, notice.app, notice.caller.ifBlank { "Unknown" }, null)
        }
    }

    private suspend fun decideAndAlert(context: Context, key: String, raw: VoipCallNotice) {
        val notice = raw.copy(caller = VoipCallParser.usableCaller(raw.caller) ?: raw.caller.ifBlank { VoipCallParser.UNKNOWN_CALLER })
        if (CallStatusFilter.isStatusCallRow(notice.caller)) return
        val app = PandoraApp.instance
        val settings = app.repo.settings.current()
        var contacts = ContactNameCache.ensureLoaded(context)
        if (settings.shieldEnabled && settings.callScreen && settings.voipWarnings && settings.matchVoipNames) {
            val preview = ContactResolver.resolve(notice.caller, notice.number, contacts)
            if (!preview.matched) {
                ContactNameCache.refresh(context)
                contacts = ContactNameCache.snapshot()
            }
        }
        if (!settings.shieldEnabled || !settings.callScreen || !settings.voipWarnings) {
            android.util.Log.i("PandoraVoip", "skip pkg=${notice.packageName} shield=${settings.shieldEnabled} calls=${settings.callScreen} voip=${settings.voipWarnings}")
            android.util.Log.i(
                "PandoraVoip",
                "decision pkg=${notice.packageName} callerType=${callerType(notice)} caller=${notice.caller} decision=Not trusted match=${ContactResolver.NONE}",
            )
            AlertPoster.postVoipWarning(context, notice.app, notice.caller, null)
            return
        }
        val match = if (settings.matchVoipNames) {
            ContactResolver.resolve(
                notice.caller,
                notice.number,
                contacts,
                listOfNotNull(notice.caller, notice.number).joinToString(" "),
            )
        } else {
            ContactMatch(false, null, "VoIP name matching is off.", false)
        }
        val contactNumbers = contacts.flatMap { it.numbers }
        val subject = notice.number ?: notice.caller
        val decision = CallRules.decide(
            number = notice.number ?: if (notice.caller.equals("unknown", true) || notice.caller.equals(VoipCallParser.UNKNOWN_CALLER, true)) "unknown" else notice.caller,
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
            match.matched -> com.squeezecoin.pandorashield.engine.GateVerdict.PASS
            else -> com.squeezecoin.pandorashield.engine.GateVerdict.HOLD
        }
        val matchReason = when {
            match.matched && match.byNumber -> ContactResolver.BY_NUMBER
            match.matched -> "Matched by display name only. VoIP apps do not expose verified numbers to notification listeners."
            else -> ContactResolver.NONE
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
            subject = match.displayName ?: subject,
            gate = gate,
            headline = if (gate.name == "PASS") "VoIP call noted" else "VoIP call warning",
            pandoraVerdict = VerdictMapper.pandoraFromGate(gate),
            reason = reason,
            nextStep = "Pandora cannot answer or block this app call. Decide before you pick up.",
            flags = listOf(Flag(if (gate.name == "BLOCK") "red" else "amber", "voip_call", reason, notice.app)),
        )
        val dedup = listOf(notice.packageName.ifBlank { notice.app }, key, gate.name).joinToString("|")
        val receipt = try {
            if (app.repo.receiptsSeen(dedup)) null else app.repo.storeCall(
                result,
                sourceKind = "VOIP_CALL",
                dedupeKey = dedup,
                packageName = notice.packageName,
            )
        } catch (error: Exception) {
            com.squeezecoin.pandorashield.engine.ShieldLog.e("VoIP receipt store failed", error)
            null
        }
        val alertName = match.displayName ?: notice.caller
        val decisionLabel = if (match.matched && gate.name != "BLOCK") "In contacts" else "Not trusted"
        android.util.Log.i(
            "PandoraVoip",
            "decision pkg=${notice.packageName} callerType=${callerType(notice)} caller=${notice.caller} decision=$decisionLabel match=$matchReason",
        )
        if (match.matched && gate.name != "BLOCK") {
            AlertPoster.postVoipInContacts(context, notice.app, alertName, receipt?.receiptId)
        } else if (notice.missed) {
            AlertPoster.postVoipMissed(context, notice.app, alertName, receipt?.receiptId)
        } else {
            VoipWarningOverlay.showOrNotify(context, notice.copy(caller = alertName), receipt?.receiptId)
        }
    }

    private fun callerType(notice: VoipCallNotice): String =
        if (CallRules.looksLikePhone(notice.caller) || CallRules.looksLikePhone(notice.number)) "number" else "name"
}
