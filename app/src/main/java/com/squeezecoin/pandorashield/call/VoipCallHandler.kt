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
        try {
            decideAndAlert(context, key, notice)
        } catch (error: Exception) {
            seen.remove(key)
            android.util.Log.i(
                "PandoraVoip",
                "decision pkg=${notice.packageName} callerType=unknown caller=${notice.caller} decision=Not trusted",
            )
            com.squeezecoin.pandorashield.engine.ShieldLog.e("VoIP call handling failed", error)
            AlertPoster.postVoipWarning(context, notice.app, notice.caller.ifBlank { "Unknown" }, null)
        }
    }

    private suspend fun decideAndAlert(context: Context, key: String, raw: VoipCallNotice) {
        val notice = raw.copy(caller = VoipCallParser.usableCaller(raw.caller) ?: raw.caller.ifBlank { "unknown" })
        val app = PandoraApp.instance
        val settings = app.repo.settings.current()
        if (!settings.shieldEnabled || !settings.callScreen || !settings.voipWarnings) {
            android.util.Log.i("PandoraVoip", "skip pkg=${notice.packageName} shield=${settings.shieldEnabled} calls=${settings.callScreen} voip=${settings.voipWarnings}")
            android.util.Log.i(
                "PandoraVoip",
                "decision pkg=${notice.packageName} callerType=${callerType(notice)} caller=${notice.caller} decision=Not trusted",
            )
            AlertPoster.postVoipWarning(context, notice.app, notice.caller, null)
            return
        }
        val callerIsNumber = CallRules.looksLikePhone(notice.caller) || CallRules.looksLikePhone(notice.number)
        val numberMatch = if (settings.matchVoipNames && callerIsNumber) {
            matchNumber(notice.number ?: notice.caller, ContactNameCache.snapshot())
        } else {
            null
        }
        val nameMatch = if (settings.matchVoipNames && numberMatch == null && !CallRules.looksLikePhone(notice.caller)) {
            VoipNameMatch.decide(notice.caller, listOfNotNull(notice.caller, notice.number).joinToString(" "), ContactNameCache.snapshot())
        } else {
            VoipNameDecision(false, null, if (numberMatch != null) "Matched by number." else "VoIP name matching is off.")
        }
        val contacts = ContactNameCache.snapshot().flatMap { it.numbers }
        val subject = notice.number ?: notice.caller
        val inContacts = numberMatch != null || nameMatch.inContacts || (notice.number != null && contacts.any { CallRules.numbersMatch(notice.number, it) })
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
            numberMatch != null || nameMatch.inContacts -> com.squeezecoin.pandorashield.engine.GateVerdict.PASS
            decision.gate.name == "PASS" && inContacts && notice.number != null -> decision.gate
            else -> com.squeezecoin.pandorashield.engine.GateVerdict.HOLD
        }
        val reason = buildString {
            append("${notice.app} call from ${notice.caller}")
            notice.number?.let { append(" ($it)") }
            append(". ")
            if (numberMatch != null) {
                append("Matched by number shown by ${notice.app}. ")
            } else if (nameMatch.inContacts) {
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
        val alertName = numberMatch ?: nameMatch.displayName ?: notice.caller
        val decisionLabel = if ((numberMatch != null || nameMatch.inContacts) && gate.name != "BLOCK") "In contacts" else "Not trusted"
        android.util.Log.i(
            "PandoraVoip",
            "decision pkg=${notice.packageName} callerType=${callerType(notice)} caller=${notice.caller} decision=$decisionLabel",
        )
        if ((numberMatch != null || nameMatch.inContacts) && gate.name != "BLOCK") {
            AlertPoster.postVoipInContacts(context, notice.app, alertName, receipt?.receiptId)
        } else {
            VoipWarningOverlay.showOrNotify(context, notice.copy(caller = alertName), receipt?.receiptId)
        }
    }

    private fun callerType(notice: VoipCallNotice): String =
        if (CallRules.looksLikePhone(notice.caller) || CallRules.looksLikePhone(notice.number)) "number" else "name"

    private fun matchNumber(raw: String?, contacts: List<ContactNameRecord>): String? {
        val e164 = CallRules.toE164Us(raw) ?: raw ?: return null
        val hits = contacts.filter { contact -> contact.numbers.any { CallRules.numbersMatch(e164, it) || CallRules.toE164Us(it) == CallRules.toE164Us(e164) } }
        val ids = hits.map { it.contactId }.toSet()
        if (ids.size != 1) return null
        return hits.first().displayName
    }
}
