package com.squeezecoin.pandorashield.engine

/**
 * Scam-call screening rules. STIR/SHAKEN verification is applied when the
 * platform reports it (API 30+); older devices skip that signal.
 *
 * verificationStatus values match [android.telecom.Connection]:
 * 0 NOT_VERIFIED, 1 PASSED, 2 FAILED.
 */
object CallRules {
    const val VERIFICATION_NOT_VERIFIED = 0
    const val VERIFICATION_PASSED = 1
    const val VERIFICATION_FAILED = 2

    fun decide(
        number: String?,
        verificationStatus: Int?,
        sdkInt: Int,
        userBlocklist: Collection<String>,
        userAllowlist: Collection<String>,
        contacts: Collection<String> = emptySet(),
        filterNonContacts: Boolean = false,
        silenceUnknown: Boolean = true,
        rejectFailedStir: Boolean = true,
        rejectBlocklist: Boolean = true,
    ): CallDecision {
        val normalized = normalizeNumber(number)
        if (normalized.isEmpty() || normalized == "unknown" || normalized == "-1") {
            return CallDecision(
                action = if (silenceUnknown) CallAction.SILENCE else CallAction.FLAG,
                gate = GateVerdict.HOLD,
                reason = "Caller ID withheld or unknown. OTP-bot robocalls often hide the number.",
                headline = "Unknown caller",
            )
        }
        if (userAllowlist.any { numbersMatch(normalized, it) }) {
            return CallDecision(CallAction.ALLOW, GateVerdict.PASS, "On your allow-list.", "Allowed caller")
        }
        if (userBlocklist.any { numbersMatch(normalized, it) }) {
            return CallDecision(
                action = if (rejectBlocklist) CallAction.REJECT else CallAction.SILENCE,
                gate = GateVerdict.BLOCK,
                reason = "This number is on your block list.",
                headline = "Blocked number",
            )
        }
        if (sdkInt >= 30 && verificationStatus == VERIFICATION_FAILED) {
            return CallDecision(
                action = if (rejectFailedStir) CallAction.REJECT else CallAction.SILENCE,
                gate = GateVerdict.BLOCK,
                reason = "STIR/SHAKEN caller-ID verification failed. The displayed number is likely spoofed.",
                headline = "Spoofed caller ID",
            )
        }
        val inContactsEarly = contacts.any { numbersMatch(normalized, it) }
        if (inContactsEarly) {
            return CallDecision(
                action = CallAction.ALLOW,
                gate = GateVerdict.PASS,
                reason = "Saved contact.",
                headline = "Trusted",
            )
        }
        val prefixHit = SCAM_PREFIXES.firstOrNull { prefix -> prefixMatches(normalized, prefix) }
        if (prefixHit != null) {
            return CallDecision(
                action = CallAction.SILENCE,
                gate = GateVerdict.HOLD,
                reason = "Matches a known high-risk prefix ($prefixHit), often used by IRS/SSA/tech-support robocalls.",
                headline = "High-risk prefix",
            )
        }
        if (looksLikeWangiri(normalized)) {
            return CallDecision(
                action = CallAction.SILENCE,
                gate = GateVerdict.HOLD,
                reason = "Wangiri-style one-ring international pattern.",
                headline = "Wangiri pattern",
            )
        }
        val inContacts = false
        if (filterNonContacts && contacts.isNotEmpty() && !inContacts) {
            return CallDecision(
                action = CallAction.SILENCE,
                gate = GateVerdict.HOLD,
                reason = "Not in your contacts. Optional non-contacts filter is on.",
                headline = "Not trusted",
            )
        }
        if (sdkInt >= 30 && verificationStatus == VERIFICATION_PASSED) {
            return CallDecision(
                action = CallAction.ALLOW,
                gate = GateVerdict.HOLD,
                reason = "STIR/SHAKEN passed. That means the number was not spoofed, not that the caller is trusted.",
                headline = "Not trusted",
            )
        }
        return CallDecision(
            action = CallAction.FLAG,
            gate = GateVerdict.HOLD,
            reason = "Caller ID was not verified (STIR/SHAKEN), or verification is unavailable.",
            headline = "Not trusted",
        )
    }

    fun trusted(decision: CallDecision): Boolean = decision.gate == GateVerdict.PASS

    fun toE164Us(number: String?): String? {
        if (number.isNullOrBlank()) return null
        val digits = digits(number)
        return when {
            digits.length == 10 -> "+1$digits"
            digits.length == 11 && digits.startsWith("1") -> "+$digits"
            number.trim().startsWith("+") && digits.length >= 8 -> "+$digits"
            else -> null
        }
    }

    fun looksLikePhone(value: String?): Boolean {
        if (value.isNullOrBlank()) return false
        val digits = digits(value)
        if (digits.length < 7) return false
        val stripped = value.filter { !it.isWhitespace() && it != '-' && it != '(' && it != ')' && it != '.' && it != '+' }
        return stripped.all { it.isDigit() } && digits.length >= 7
    }

    fun normalizeNumber(number: String?): String {
        if (number.isNullOrBlank()) return ""
        val trimmed = number.trim()
        if (trimmed.equals("unknown", true) || trimmed == "-1" || trimmed == "-2") return "unknown"
        val plus = trimmed.startsWith("+")
        val d = digits(trimmed)
        return if (plus) "+$d" else d
    }

    fun digits(number: String): String = number.filter { it.isDigit() }

    fun numbersMatch(a: String, b: String): Boolean {
        val da = digits(a)
        val db = digits(b)
        if (da.isEmpty() || db.isEmpty()) return false
        if (da == db) return true
        val aForeign = a.trim().startsWith("+") && !da.startsWith("1")
        val bForeign = b.trim().startsWith("+") && !db.startsWith("1")
        if (aForeign || bForeign) return false
        val na = nationalUs(da)
        val nb = nationalUs(db)
        if (na != null && na == nb) return true
        return false
    }

    private fun prefixMatches(normalized: String, prefix: String): Boolean {
        val d = digits(normalized)
        val national = nationalUs(d)
        if (national != null) {
            return national.startsWith(prefix) || d.startsWith(prefix) ||
                (prefix.startsWith("1") && prefix.length > 1 && national.startsWith(prefix.drop(1)))
        }
        return normalized.startsWith("+$prefix") || d.startsWith(prefix)
    }

    /** US national 10-digit form for +1, 1, and bare 10-digit numbers. */
    fun nationalUs(digits: String): String? = when {
        digits.length == 10 -> digits
        digits.length == 11 && digits.startsWith("1") -> digits.substring(1)
        else -> null
    }

    fun looksLikeWangiri(number: String): Boolean {
        val d = digits(number)
        // Short international callbacks that ring once: 12+ digits, not US/CA +1.
        if (d.length < 11) return false
        if (d.startsWith("1") && d.length == 11) return false
        return WANGIRI_PREFIXES.any { d.startsWith(it) }
    }

    val SCAM_PREFIXES = listOf(
        "1900", "1976", "1844", "1800", // frequently abused toll-free / premium patterns in US robocall reports
        "232", "284", "473", "649", "664", "721", "767", "784", "809", "829", "849", "868", "869", "876",
        "900",
    )

    val WANGIRI_PREFIXES = listOf(
        "232", "284", "473", "649", "664", "767", "784", "809", "829", "849", "868", "869", "876", "881", "882", "883",
    )

    const val OTP_WARNING =
        "No real company asks you to type a login code or SSN into a call they made. " +
            "If this caller asked for a one-time code, password, or Social Security number, hang up. " +
            "That is the OTP-bot robocall scam: they trigger a real login text, then pose as support to steal the code."
}
