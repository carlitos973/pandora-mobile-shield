package com.squeezecoin.pandorashield.call

import android.content.Context
import android.os.Build
import android.provider.ContactsContract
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
        val contacts = loadContacts(context)
        val subject = notice.number ?: notice.caller
        val inContacts = notice.number != null && contacts.any { CallRules.numbersMatch(notice.number, it) }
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
        val unknownName = notice.number == null && !notice.caller.equals("unknown", true)
        val gate = when {
            decision.gate.name == "PASS" && inContacts -> decision.gate
            decision.gate.name == "PASS" && unknownName -> com.squeezecoin.pandorashield.engine.GateVerdict.HOLD
            decision.gate.name == "PASS" -> com.squeezecoin.pandorashield.engine.GateVerdict.HOLD
            else -> decision.gate
        }
        val reason = buildString {
            append("${notice.app} call from ${notice.caller}")
            notice.number?.let { append(" ($it)") }
            append(". ")
            if (inContacts) append("Caller matches a contact. ")
            else if (notice.number == null) append("No phone number was in the notification. ")
            else append("Caller is not in contacts. ")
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
        if (gate.name != "PASS") {
            VoipWarningOverlay.showOrNotify(context, notice, receipt.receiptId)
        }
    }

    private fun loadContacts(context: Context): Set<String> {
        val out = mutableSetOf<String>()
        try {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
                null,
                null,
                null,
            )?.use { c ->
                val idx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (c.moveToNext()) if (idx >= 0) out += c.getString(idx)
            }
        } catch (_: SecurityException) {
        }
        return out
    }
}
