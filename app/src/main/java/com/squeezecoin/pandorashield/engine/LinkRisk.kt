package com.squeezecoin.pandorashield.engine

/** Raises link verdicts for signals scanners miss when a scheme or hostname is disguised. */
object LinkRisk {
    fun label(gate: GateVerdict): String = when (gate) {
        GateVerdict.BLOCK -> "Block"
        GateVerdict.HOLD, GateVerdict.INCOMPLETE -> "Warn"
        GateVerdict.CLEAR -> "No red flags found"
        else -> "Safe"
    }

    fun apply(base: ScanResult, link: FoundLink, sender: String?): ScanResult {
        val reasons = mutableListOf<String>()
        if (link.http) reasons += "not secure http"
        if (link.obfuscated) reasons += "obfuscated link"
        if (link.lookalike) reasons += "lookalike characters"
        if (link.punycode) reasons += "punycode hostname"
        if (link.ip) reasons += "link uses a raw IP address"
        val notes = mutableListOf<String>()
        if (link.shortener) notes += "shortened link, destination hidden"
        val gate = when {
            base.gate == GateVerdict.BLOCK -> GateVerdict.BLOCK
            reasons.isNotEmpty() -> GateVerdict.HOLD
            else -> base.gate
        }
        val reason = buildString {
            if (!sender.isNullOrBlank()) append("Sender: ").append(sender.trim()).append(". ")
            if (reasons.isNotEmpty()) append(reasons.joinToString("; ")).append(". ")
            if (notes.isNotEmpty()) append(notes.joinToString("; ")).append(". ")
            append(base.reason)
            if (gate == GateVerdict.PASS) append(" HTTPS is not a trust signal.")
        }
        return base.copy(
            subject = link.url,
            gate = gate,
            headline = label(gate),
            pandoraVerdict = VerdictMapper.pandoraFromGate(gate),
            reason = reason.trim(),
            flags = base.flags + reasons.map { Flag(if (gate == GateVerdict.BLOCK) "red" else "amber", "link_risk", it, "local") },
        )
    }
}
