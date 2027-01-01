package com.squeezecoin.pandorashield.engine

/**
 * Maps Pandora's Box verdict language onto the mobile gate (PASS / HOLD / BLOCK)
 * and back onto receipt headlines the dashboard already understands.
 */
object VerdictMapper {
    fun gateFromPandora(verdict: String?): GateVerdict {
        val v = verdict?.trim()?.uppercase()?.replace('_', ' ') ?: return GateVerdict.HOLD
        return when (v) {
            "HIGH RISK", "HIGH_RISK", "BLOCK", "SCAM", "DRAINER", "WALLET DRAINER", "WALLET_DRAINER",
            "FAKE CLAIM PORTAL", "FAKE_CLAIM_PORTAL", "FAKE REWARD SITE", "FAKE_REWARD_SITE",
            "LOOKALIKE DOMAIN", "LOOKALIKE_DOMAIN",
            -> GateVerdict.BLOCK
            "NO RED FLAGS", "NO RED FLAGS FOUND", "NO_RED_FLAGS", "CLEAN", "PASS", "LEGITIMATE",
            -> GateVerdict.PASS
            "INCOMPLETE", "NOT ENOUGH DATA", "INSUFFICIENT EVIDENCE",
            "INSUFFICIENT_EVIDENCE", "UNCLEAR",
            -> GateVerdict.INCOMPLETE
            "CAUTION", "WATCH", "HOLD",
            -> GateVerdict.HOLD
            else -> GateVerdict.HOLD
        }
    }

    fun pandoraFromGate(gate: GateVerdict, incomplete: Boolean = false): String = when {
        gate == GateVerdict.INCOMPLETE || (incomplete && gate != GateVerdict.BLOCK) -> "INSUFFICIENT EVIDENCE"
        gate == GateVerdict.BLOCK -> "HIGH RISK"
        gate == GateVerdict.HOLD -> "WATCH"
        else -> "CLEAN"
    }

    fun headline(gate: GateVerdict, incomplete: Boolean = false): String = when {
        gate == GateVerdict.INCOMPLETE || (incomplete && gate != GateVerdict.BLOCK) -> "NOT ENOUGH DATA"
        gate == GateVerdict.BLOCK -> "HIGH RISK"
        gate == GateVerdict.HOLD -> "CAUTION"
        else -> "NO RED FLAGS FOUND"
    }

    fun nextStep(gate: GateVerdict, kind: ScanKind): String = when (gate) {
        GateVerdict.BLOCK -> when (kind) {
            ScanKind.CALL -> "Do not share codes or personal data. Hang up. " + CallRules.OTP_WARNING
            ScanKind.CA, ScanKind.SHARE, ScanKind.CLIPBOARD, ScanKind.TX ->
                "Do not sign, swap, or connect a wallet. This mint or link tripped a Pandora red flag."
            else -> "Do not click its links and never connect your wallet."
        }
        GateVerdict.HOLD, GateVerdict.INCOMPLETE -> when (kind) {
            ScanKind.CALL -> CallRules.OTP_WARNING
            else -> "Pause. Confirm the domain and contract address from an official source before you tap or sign."
        }
        GateVerdict.PASS ->
            "No red flags found on the checks that ran. That is not a safety guarantee."
    }

    fun tokenLevel(flags: List<Flag>, coreMissing: Int): Pair<String, GateVerdict> {
        val reds = flags.any { it.level == "red" }
        val ambers = flags.any { it.level == "amber" }
        return when {
            reds -> "HIGH RISK" to GateVerdict.BLOCK
            coreMissing >= 2 -> "INSUFFICIENT EVIDENCE" to GateVerdict.INCOMPLETE
            ambers -> "WATCH" to GateVerdict.HOLD
            else -> "CLEAN" to GateVerdict.PASS
        }
    }
}
