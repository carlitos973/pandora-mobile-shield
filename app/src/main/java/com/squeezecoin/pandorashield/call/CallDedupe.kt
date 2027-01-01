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

    fun collapse(rows: List<ReceiptEntity>, windowMs: Long = WINDOW_MS): List<ReceiptEntity> {
        val kept = mutableListOf<ReceiptEntity>()
        rows.sortedByDescending { it.createdAt }.forEach { row ->
            val dup = isDuplicate(row.subject, row.sourceKind, row.gate, row.reason, row.createdAt, kept, windowMs)
            if (dup == null) kept += row
        }
        return kept
    }
}
