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
        if (!seen.add(key)) return
        val app = PandoraApp.instance
        val settings = app.repo.settings.current()
        if (!settings.shieldEnabled || !settings.callScreen || !settings.voipWarnings) return
        val nameMatch = if (settings.matchVoipNames) {
            VoipNameMatch.decide(notice.caller, listOfNotNull(notice.caller, notice.number).joinToString(" "), ContactNameCache.snapshot())
        } else {
            VoipNameDecision(false, null, "VoIP name matching is off.")
        }
        val contacts = ContactNameCache.snapshot().flatMap { it.numbers }
        val subject = notice.number ?: notice.caller
        val inContacts = nameMatch.inContacts || (notice.number != null && contacts.any { CallRules.numbersMatch(notice.number, it) })
        val decision = CallRules.decide(
            number = notice.number ?: if (notice.caller.equals("unknown", true)) "unknown" else notice.caller,
            verificationStatus = null,
            sdkInt = Build.VERSION.SDK_INT,
            userBlocklist = app.repo.blockNumbers(),
            userAllowlist = app.repo.allowNumbers(),
            contacts = contacts,
            filterNonContacts = settings.filterNonContacts,
            silenceUnknown = settings.silenceUnknown,
        )
        val gate = when {
            decision.gate.name == "BLOCK" -> decision.gate
            nameMatch.inContacts -> com.squeezecoin.pandorashield.engine.GateVerdict.PASS
            decision.gate.name == "PASS" && inContacts && notice.number != null -> decision.gate
            else -> com.squeezecoin.pandorashield.engine.GateVerdict.HOLD
        }
        val reason = buildString {
            append("${notice.app} call from ${notice.caller}")
            notice.number?.let { append(" ($it)") }
            append(". ")
            if (nameMatch.inContacts) {
                append("Matched by display name only. VoIP apps do not expose verified numbers to notification listeners. ")
            } else if (inContacts) {
                append("Caller matches a contact. ")
            } else if (notice.number == null) {
                append("No phone number was in the notification. ")
            } else {
                append("Caller is not in contacts. ")
            }
            append(decision.reason)
            append(" Pandora cannot block ${notice.app} calls. ")
            append(CallRules.OTP_WARNING)
        }
        val result = ScanResult(
            kind = ScanKind.CALL,
            subject = subject,
            gate = gate,
            headline = if (gate.name == "PASS") "VoIP call noted" else "VoIP call warning",
            pandoraVerdict = VerdictMapper.pandoraFromGate(gate),
            reason = reason,
            nextStep = "Pandora cannot answer or block this app call. Decide before you pick up.",
            flags = listOf(Flag(if (gate.name == "BLOCK") "red" else "amber", "voip_call", reason, notice.app)),
        )
        val dedup = listOf(notice.packageName.ifBlank { notice.app }, key, gate.name).joinToString("|")
        if (app.repo.receiptsSeen(dedup)) return
        val receipt = app.repo.storeCall(result, sourceKind = "VOIP_CALL", dedupeKey = dedup)
        if (nameMatch.inContacts && gate.name != "BLOCK") {
            AlertPoster.postVoipInContacts(context, notice.app, nameMatch.displayName ?: notice.caller, receipt.receiptId)
        } else {
            VoipWarningOverlay.showOrNotify(context, notice, receipt.receiptId)
        }
    }
}
