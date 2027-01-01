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
            val contacts = if (s.filterNonContacts) loadContacts() else emptySet()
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

        val result = ScanResult(
            kind = ScanKind.CALL,
            subject = number ?: "unknown",
            gate = decision.gate,
            headline = decision.headline,
            pandoraVerdict = VerdictMapper.pandoraFromGate(decision.gate),
            reason = decision.reason,
            nextStep = VerdictMapper.nextStep(decision.gate, ScanKind.CALL),
            flags = listOf(Flag(if (decision.gate == GateVerdict.BLOCK) "red" else if (decision.gate == GateVerdict.HOLD) "amber" else "ok", "call", decision.reason, "local")),
        )
        runBlocking { app.repo.storeCall(result) }
        if (decision.gate != GateVerdict.PASS) {
            AlertPoster.postCallWarning(this, number ?: "unknown", decision.reason)
        }
    }

    private fun loadContacts(): Set<String> {
        val out = mutableSetOf<String>()
        try {
            contentResolver.query(
                android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER),
                null,
                null,
                null,
            )?.use { c ->
                val idx = c.getColumnIndex(android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (c.moveToNext()) {
                    if (idx >= 0) out += c.getString(idx)
                }
            }
        } catch (_: SecurityException) {
        }
        return out
    }
}
