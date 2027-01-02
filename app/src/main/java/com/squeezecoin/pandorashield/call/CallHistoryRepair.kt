package com.squeezecoin.pandorashield.call

import com.squeezecoin.pandorashield.data.ReceiptEntity
import com.squeezecoin.pandorashield.engine.CallRules
import com.squeezecoin.pandorashield.engine.VerdictMapper
import org.json.JSONObject

data class CallRepairPlan(
    val deleteIds: List<String>,
    val updates: List<ReceiptEntity>,
)

/**
 * Re-evaluates stored call rows against the current contact list and filters.
 */
object CallHistoryRepair {
    fun plan(rows: List<ReceiptEntity>, contacts: List<ContactNameRecord>): CallRepairPlan {
        val delete = mutableListOf<String>()
        val kept = mutableListOf<ReceiptEntity>()
        rows.filter { it.kind == "CALL" || it.sourceKind == "PSTN_CALL" || it.sourceKind == "VOIP_CALL" }
            .forEach { row ->
                if (CallStatusFilter.isStatusCallRow(row.subject, row.reason, row.headline) ||
                    isDialerVoipRow(row) ||
                    CallJunkFilter.isJunkCallRow(row)
                ) {
                    delete += row.receiptId
                } else {
                    kept += try {
                        markLegacy(reevaluate(row, contacts))
                    } catch (_: Exception) {
                        markLegacy(row)
                    }
                }
            }
        val collapsed = CallDedupe.collapse(kept)
        val collapsedIds = collapsed.map { it.receiptId }.toSet()
        kept.filter { it.receiptId !in collapsedIds }.forEach { delete += it.receiptId }
        val original = rows.associateBy { it.receiptId }
        val updates = collapsed.filter { next ->
            val prev = original[next.receiptId] ?: return@filter false
            prev.gate != next.gate || prev.reason != next.reason || prev.headline != next.headline ||
                prev.subject != next.subject || prev.flagged != next.flagged
        }
        return CallRepairPlan(delete.distinct(), updates)
    }

    fun isDialerVoipRow(row: ReceiptEntity): Boolean {
        if (row.sourceKind != "VOIP_CALL") return false
        val pkg = row.packageName.orEmpty()
        if (pkg.isNotBlank() && VoipCallParser.isSystemDialer(pkg)) return true
        val blob = "${row.reason} ${row.subject} ${row.json}"
        return blob.contains("com.android.dialer") ||
            blob.contains("com.google.android.dialer") ||
            blob.contains("com.android.server.telecom") ||
            blob.contains("com.samsung.android.incallui")
    }

    fun markLegacy(row: ReceiptEntity): ReceiptEntity {
        if (!row.packageName.isNullOrBlank()) return row
        if (row.sourceKind == "PSTN_CALL") return row
        if (row.kind != "CALL" && row.sourceKind != "VOIP_CALL") return row
        if (row.headline.startsWith("Old build row") || row.headline.startsWith("Earlier build")) {
            return if (row.headline.startsWith("Old build row")) row
            else row.copy(headline = "Old build row")
        }
        return row.copy(headline = "Old build row")
    }

    fun reevaluate(row: ReceiptEntity, contacts: List<ContactNameRecord>): ReceiptEntity {
        if (row.gate == "BLOCK") return withReason(row, row.reason)
        val number = row.subject.takeIf { CallRules.looksLikePhone(it) }
        val match = ContactResolver.resolve(row.subject, number, contacts, row.reason)
        if (!match.matched) {
            val reason = ensureReason(row.reason, ContactResolver.NONE)
            return withReason(row, reason)
        }
        val voip = row.sourceKind == "VOIP_CALL"
        val matchLine = if (match.byNumber) {
            ContactResolver.BY_NUMBER
        } else {
            "Matched by display name only. VoIP apps do not expose verified numbers to notification listeners."
        }
        val reason = ensureReason(row.reason, matchLine)
        val nameOnly = !match.byNumber
        val updated = row.copy(
            gate = if (nameOnly) "HOLD" else "PASS",
            pandoraVerdict = VerdictMapper.pandoraFromGate(
                if (nameOnly) com.squeezecoin.pandorashield.engine.GateVerdict.HOLD
                else com.squeezecoin.pandorashield.engine.GateVerdict.PASS,
            ),
            headline = if (nameOnly) "Not trusted" else if (voip) "VoIP call noted" else "Trusted",
            subject = match.displayName ?: row.subject,
            reason = reason,
            flagged = nameOnly,
        )
        return rehash(updated)
    }

    private fun withReason(row: ReceiptEntity, reason: String): ReceiptEntity {
        if (row.reason == reason) return row
        return rehash(row.copy(reason = reason))
    }

    private fun ensureReason(reason: String, line: String): String {
        if (reason.contains(line) || (line == ContactResolver.BY_NAME && reason.contains("Matched by display name only"))) {
            return reason
        }
        return "$line. $reason"
    }

    private fun rehash(row: ReceiptEntity): ReceiptEntity {
        return try {
            val json = JSONObject(row.json.ifBlank { "{}" })
            json.put("reason", row.reason)
            json.put("gate", row.gate)
            json.put("headline", row.headline)
            json.put("subject", row.subject)
            json.put("verdict", row.pandoraVerdict)
            json.put("flagged", row.flagged)
            json.put("receipt_id", row.receiptId)
            val hash = com.squeezecoin.pandorashield.engine.ReceiptCanonical.hashReceipt(json)
            row.copy(json = json.toString(), hash = hash)
        } catch (_: Exception) {
            row
        }
    }
}
