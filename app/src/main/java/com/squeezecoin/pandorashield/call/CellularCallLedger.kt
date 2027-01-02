package com.squeezecoin.pandorashield.call

import com.squeezecoin.pandorashield.data.HomeStats
import com.squeezecoin.pandorashield.data.ReceiptEntity

/** Each cellular screen writes its own visible call row. */
object CellularCallLedger {
    const val REBIND_MS = 2_000L

    fun sameRingRebound(existing: ReceiptEntity, subject: String, nowMs: Long): Boolean {
        if (existing.sourceKind != "PSTN_CALL") return false
        if (nowMs - existing.createdAt > REBIND_MS) return false
        return CallDedupe.callerKey(existing.subject) == CallDedupe.callerKey(subject) ||
            CallRulesDigits.same(existing.subject, subject)
    }

    fun screenedCount(rows: List<ReceiptEntity>): Long = HomeStats.counts(rows).callsScreened
}

private object CallRulesDigits {
    fun same(a: String, b: String): Boolean =
        com.squeezecoin.pandorashield.engine.CallRules.numbersMatch(a, b)
}
