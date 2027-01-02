package com.squeezecoin.pandorashield.call

import android.os.Build
import android.telecom.Call
import android.telecom.CallScreeningService
import com.squeezecoin.pandorashield.PandoraApp
import com.squeezecoin.pandorashield.engine.CallAction
import com.squeezecoin.pandorashield.engine.CallRules
import com.squeezecoin.pandorashield.engine.GateVerdict
import com.squeezecoin.pandorashield.notify.AlertPoster
import kotlinx.coroutines.launch

class ScamCallScreeningService : CallScreeningService() {
    override fun onScreenCall(callDetails: Call.Details) {
        if (callDetails.callDirection != Call.Details.DIRECTION_INCOMING) {
            respondToCall(callDetails, CallResponse.Builder().build())
            return
        }
        CallStateWatcher.start(this)
        val number = CellularScreening.numberFromHandle(callDetails.handle?.schemeSpecificPart)
        val verification = if (Build.VERSION.SDK_INT >= 30) {
            callDetails.callerNumberVerificationStatus
        } else {
            null
        }
        val app = PandoraApp.instance
        val s = app.repo.settingsSnapshot
        val decision = if (!s.shieldEnabled || !s.callScreen) {
            com.squeezecoin.pandorashield.engine.CallDecision(
                CallAction.ALLOW, GateVerdict.PASS, "Call screening is off.", "Allowed",
            )
        } else {
            ContactNameCache.ensureLoaded(this@ScamCallScreeningService)
            ContactNameCache.refresh(this@ScamCallScreeningService)
            val contacts = ContactNameCache.snapshot().flatMap { it.numbers }.ifEmpty { loadContacts().map { it.second } }
            CallRules.decide(
                number = number,
                verificationStatus = verification,
                sdkInt = Build.VERSION.SDK_INT,
                userBlocklist = app.repo.blockedNumberSnapshot,
                userAllowlist = app.repo.allowedNumberSnapshot,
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
        ContactNameCache.refresh(this)
        val contacts = ContactNameCache.snapshot().ifEmpty {
            loadContacts().mapIndexed { index, row ->
                ContactNameRecord(index.toLong() + 1, row.first.orEmpty(), listOfNotNull(row.second))
            }
        }
        val judgement = CellularScreening.judge(
            number = number,
            contacts = contacts,
            decisionGate = decision.gate,
            decisionHeadline = decision.headline,
            decisionReason = decision.reason,
            phoneLookupName = lookupContactName(number),
        )
        val screeningOn = app.repo.settingsSnapshot.let { it.shieldEnabled && it.callScreen }
        if (!screeningOn) return
        val appContext = applicationContext
        val ringStartedAt = callDetails.creationTimeMillis.takeIf { it > 0L } ?: System.currentTimeMillis()
        val sessionId = CallSessionIds.next(this)
        app.appScope.launch {
            val receipt = app.repo.storeCall(
                judgement.result,
                sourceKind = "PSTN_CALL",
                dedupeKey = "PSTN|$sessionId|${number ?: "unknown"}|$ringStartedAt",
                createdAt = ringStartedAt,
                sessionId = sessionId,
            ) ?: return@launch
            com.squeezecoin.pandorashield.engine.PandoraLog.i(
                "PandoraCall",
                "screened number=${number ?: "unknown"} trusted=${judgement.trusted} quiet=${judgement.quiet} receipt=${receipt.receiptId}",
            )
            AlertPoster.postCallAlert(
                appContext,
                trusted = judgement.trusted,
                contactName = judgement.contactName,
                number = number,
                receiptId = receipt.receiptId,
                quiet = judgement.quiet,
            )
            if (!judgement.quiet) {
                CallAlertOverlay.show(
                    appContext,
                    judgement.trusted,
                    CallAlert.body(judgement.contactName, number),
                    receipt.receiptId,
                )
            }
        }
    }

    private fun lookupContactName(number: String?): String? {
        for (candidate in CellularScreening.lookupNumbers(number)) {
            val found = phoneLookup(candidate) ?: phoneNumberUtilsMatch(candidate)
            if (!found.isNullOrBlank()) return found
        }
        return null
    }

    private fun phoneLookup(number: String): String? {
        return try {
            val uri = android.net.Uri.withAppendedPath(
                android.provider.ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                android.net.Uri.encode(number),
            )
            contentResolver.query(
                uri,
                arrayOf(android.provider.ContactsContract.PhoneLookup.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        } catch (_: SecurityException) {
            null
        }
    }

    private fun phoneNumberUtilsMatch(number: String): String? {
        val rows = loadContacts()
        val hit = rows.firstOrNull { row ->
            val stored = row.second ?: return@firstOrNull false
            @Suppress("DEPRECATION")
            android.telephony.PhoneNumberUtils.compare(this, number, stored) ||
                CallRules.numbersMatch(number, stored)
        }
        return hit?.first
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
                    val stored = if (idx >= 0) c.getString(idx) else null
                    if (!stored.isNullOrBlank()) out += c.getString(nameIdx) to stored
                }
            }
        } catch (_: SecurityException) {
        }
        return out
    }
}
