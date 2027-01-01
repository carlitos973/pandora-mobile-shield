package com.squeezecoin.pandorashield.call

import android.os.Build
import android.telecom.Call
import android.telecom.CallScreeningService
import com.squeezecoin.pandorashield.PandoraApp
import com.squeezecoin.pandorashield.engine.CallAction
import com.squeezecoin.pandorashield.engine.CallRules
import com.squeezecoin.pandorashield.engine.Flag
import com.squeezecoin.pandorashield.engine.GateVerdict
import com.squeezecoin.pandorashield.engine.ScanKind
import com.squeezecoin.pandorashield.engine.ScanResult
import com.squeezecoin.pandorashield.engine.VerdictMapper
import com.squeezecoin.pandorashield.notify.AlertPoster
import kotlinx.coroutines.runBlocking

class ScamCallScreeningService : CallScreeningService() {
    override fun onScreenCall(callDetails: Call.Details) {
        val number = callDetails.handle?.schemeSpecificPart
        val verification = if (Build.VERSION.SDK_INT >= 30) {
            callDetails.callerNumberVerificationStatus
        } else {
            null
        }
        val app = PandoraApp.instance
        val decision = runBlocking {
            val s = app.repo.settings.current()
            if (!s.shieldEnabled || !s.callScreen) {
                return@runBlocking com.squeezecoin.pandorashield.engine.CallDecision(
                    CallAction.ALLOW, GateVerdict.PASS, "Call screening is off.", "Allowed",
                )
            }
            ContactNameCache.ensureLoaded(this@ScamCallScreeningService)
            if (ContactNameCache.snapshot().isEmpty()) ContactNameCache.refresh(this@ScamCallScreeningService)
            val contacts = ContactNameCache.snapshot().flatMap { it.numbers }.ifEmpty { loadContacts().map { it.second } }
            CallRules.decide(
                number = number,
                verificationStatus = verification,
                sdkInt = Build.VERSION.SDK_INT,
                userBlocklist = app.repo.blockNumbers(),
                userAllowlist = app.repo.allowNumbers(),
                contacts = contacts,
                filterNonContacts = s.filterNonContacts,
                silenceUnknown = s.silenceUnknown,
                rejectFailedStir = s.rejectFailedStir,
            )
        }
        val response = CallResponse.Builder()
        when (decision.action) {
            CallAction.REJECT -> {
                response.setDisallowCall(true)
                response.setRejectCall(true)
                response.setSkipCallLog(false)
                response.setSkipNotification(false)
            }
            CallAction.SILENCE -> {
                response.setDisallowCall(false)
                response.setSilenceCall(true)
                response.setSkipNotification(false)
            }
            CallAction.FLAG, CallAction.ALLOW -> {
                response.setDisallowCall(false)
            }
        }
        respondToCall(callDetails, response.build())

        ContactNameCache.ensureLoaded(this)
        val contactMatch = ContactResolver.resolve(number, number, ContactNameCache.snapshot())
        val contactName = contactMatch.displayName
            ?: loadContacts().firstOrNull { CallRules.numbersMatch(number ?: "", it.second) }?.first
        val matchReason = if (contactName != null) ContactResolver.BY_NUMBER else ContactResolver.NONE
        val gate = if (decision.gate != GateVerdict.BLOCK && contactName != null) GateVerdict.PASS else decision.gate
        val result = ScanResult(
            kind = ScanKind.CALL,
            subject = contactName ?: number ?: "unknown",
            gate = gate,
            headline = if (gate == GateVerdict.PASS) "Trusted" else decision.headline,
            pandoraVerdict = VerdictMapper.pandoraFromGate(gate),
            reason = "$matchReason. ${decision.reason}",
            nextStep = VerdictMapper.nextStep(gate, ScanKind.CALL),
            flags = listOf(Flag(if (gate == GateVerdict.BLOCK) "red" else if (gate == GateVerdict.HOLD) "amber" else "ok", "call", decision.reason, "local")),
        )
        val receipt = runBlocking { app.repo.storeCall(result) } ?: return
        val screeningOn = runBlocking {
            val s = app.repo.settings.current()
            s.shieldEnabled && s.callScreen
        }
        if (!screeningOn) return
        val trusted = gate == GateVerdict.PASS
        val quiet = trusted && contactName != null
        AlertPoster.postCallAlert(
            this,
            trusted = trusted,
            contactName = contactName,
            number = number,
            receiptId = receipt.receiptId,
            quiet = quiet,
        )
        if (!quiet) {
            CallAlertOverlay.show(this, trusted, CallAlert.body(contactName, number), receipt.receiptId)
        }
    }

    private fun loadContacts(): List<Pair<String?, String>> {
        val out = mutableListOf<Pair<String?, String>>()
        try {
            contentResolver.query(
                android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(
                    android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER,
                ),
                null,
                null,
                null,
            )?.use { c ->
                val nameIdx = c.getColumnIndex(android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val idx = c.getColumnIndex(android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (c.moveToNext()) {
                    if (idx >= 0) out += c.getString(nameIdx) to c.getString(idx)
                }
            }
        } catch (_: SecurityException) {
        }
        return out
    }
}
