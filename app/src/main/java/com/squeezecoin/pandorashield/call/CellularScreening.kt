package com.squeezecoin.pandorashield.call

import com.squeezecoin.pandorashield.engine.CallRules
import com.squeezecoin.pandorashield.engine.Flag
import com.squeezecoin.pandorashield.engine.GateVerdict
import com.squeezecoin.pandorashield.engine.ScanKind
import com.squeezecoin.pandorashield.engine.ScanResult
import com.squeezecoin.pandorashield.engine.VerdictMapper

data class CellularJudgement(
    val number: String?,
    val contactName: String?,
    val trusted: Boolean,
    val quiet: Boolean,
    val result: ScanResult,
)

/**
 * Cellular screening decision. Saved contacts match across E.164, national,
 * and formatted numbers. A matched contact is Trusted and quiet.
 */
object CellularScreening {
    fun numberFromHandle(schemeSpecificPart: String?): String? {
        val raw = schemeSpecificPart?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val decoded = runCatching { java.net.URLDecoder.decode(raw, Charsets.UTF_8.name()) }.getOrDefault(raw)
        return decoded.substringBefore(";").substringBefore(",").trim().ifBlank { null }
    }

    fun lookupNumbers(number: String?): List<String> {
        val raw = number?.trim().orEmpty()
        if (raw.isEmpty()) return emptyList()
        val digits = CallRules.digits(raw)
        val national = CallRules.nationalUs(digits)
        val e164 = CallRules.toE164Us(raw)
        return listOfNotNull(raw, e164, national, digits.takeIf { it.isNotBlank() }).distinct()
    }

    fun contactName(
        number: String?,
        contacts: List<ContactNameRecord>,
        phoneLookupName: String? = null,
    ): String? {
        lookupNumbers(number).forEach { candidate ->
            ContactResolver.matchNumber(candidate, contacts)?.let { return it }
        }
        return phoneLookupName?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun judge(
        number: String?,
        contacts: List<ContactNameRecord>,
        decisionGate: GateVerdict,
        decisionHeadline: String,
        decisionReason: String,
        phoneLookupName: String? = null,
    ): CellularJudgement {
        val name = contactName(number, contacts, phoneLookupName)
        val gate = if (decisionGate != GateVerdict.BLOCK && name != null) GateVerdict.PASS else decisionGate
        val matchReason = if (name != null) "Contact number match" else "No contact match"
        val result = ScanResult(
            kind = ScanKind.CALL,
            subject = name ?: number ?: "unknown",
            gate = gate,
            headline = if (gate == GateVerdict.PASS) "Trusted" else decisionHeadline,
            pandoraVerdict = VerdictMapper.pandoraFromGate(gate),
            reason = buildString {
                append(matchReason)
                append(". ")
                if (!number.isNullOrBlank()) append("Number $number. ")
                append(decisionReason)
            },
            nextStep = VerdictMapper.nextStep(gate, ScanKind.CALL),
            flags = listOf(
                Flag(
                    if (gate == GateVerdict.BLOCK) "red" else if (gate == GateVerdict.HOLD) "amber" else "ok",
                    "call",
                    decisionReason,
                    "local",
                ),
            ),
        )
        val trusted = gate == GateVerdict.PASS
        return CellularJudgement(
            number = number,
            contactName = name,
            trusted = trusted,
            quiet = trusted && name != null,
            result = result,
        )
    }
}
