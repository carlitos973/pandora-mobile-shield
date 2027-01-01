package com.squeezecoin.pandorashield.call

import com.squeezecoin.pandorashield.data.ReceiptEntity
import com.squeezecoin.pandorashield.engine.CallRules

object CallDedupe {
    const val WINDOW_MS = 120_000L

    fun callerKey(subject: String?, number: String? = null): String {
        val raw = number?.takeIf { it.isNotBlank() } ?: subject.orEmpty()
        val e164 = CallRules.toE164Us(raw)
        if (e164 != null) return e164
        if (CallRules.looksLikePhone(raw)) return CallRules.digits(raw)
        return VoipNameMatch.normalize(raw).ifBlank { raw.trim().lowercase() }
    }

    fun verdictKey(sourceKind: String, gate: String, reason: String): String {
        val label = when {
            sourceKind == "VOIP_CALL" && (gate == "PASS" || reason.contains(ContactResolver.BY_NUMBER) || reason.contains("Matched by display name") || reason.contains(ContactResolver.BY_NAME)) -> "In contacts"
            sourceKind == "VOIP_CALL" -> "Not trusted"
            gate == "PASS" -> "Trusted"
            else -> "Not trusted"
        }
        return "$sourceKind|$label"
    }

    fun isDuplicate(
        subject: String,
        sourceKind: String,
        gate: String,
        reason: String,
        createdAt: Long,
        existing: List<ReceiptEntity>,
        windowMs: Long = WINDOW_MS,
    ): ReceiptEntity? {
        val key = callerKey(subject)
        val verdict = verdictKey(sourceKind, gate, reason)
        return existing.firstOrNull { row ->
            callerKey(row.subject) == key &&
                verdictKey(row.sourceKind, row.gate, row.reason) == verdict &&
                kotlin.math.abs(createdAt - row.createdAt) <= windowMs
        }
    }

    fun sameRingSession(a: ReceiptEntity, b: ReceiptEntity, windowMs: Long = WINDOW_MS): Boolean {
        if (a.sourceKind != "VOIP_CALL" || b.sourceKind != "VOIP_CALL") return false
        val pkgA = a.packageName ?: return false
        val pkgB = b.packageName ?: return false
        if (pkgA != pkgB) return false
        if (kotlin.math.abs(a.createdAt - b.createdAt) > windowMs) return false
        val app = VoipCallParser.appName(pkgA)
        return VoipCallParser.weakCaller(a.subject, app) || VoipCallParser.weakCaller(b.subject, app)
    }

    fun collapse(rows: List<ReceiptEntity>, windowMs: Long = WINDOW_MS): List<ReceiptEntity> {
        val kept = mutableListOf<ReceiptEntity>()
        rows.sortedByDescending { it.createdAt }.forEach { row ->
            val dup = isDuplicate(row.subject, row.sourceKind, row.gate, row.reason, row.createdAt, kept, windowMs)
                ?: kept.firstOrNull { other -> sameRingSession(row, other, windowMs) }
            if (dup == null) {
                kept += row
            } else if (VoipCallParser.weakCaller(dup.subject, dup.packageName?.let { VoipCallParser.appName(it) }) &&
                !VoipCallParser.weakCaller(row.subject, row.packageName?.let { VoipCallParser.appName(it) })
            ) {
                kept.remove(dup)
                kept += row
            }
        }
        return kept.sortedByDescending { it.createdAt }
    }
}
