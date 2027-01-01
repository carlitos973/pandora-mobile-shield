package com.squeezecoin.pandorashield.call

import com.google.common.truth.Truth.assertThat
import com.squeezecoin.pandorashield.data.HomeStatKind
import com.squeezecoin.pandorashield.data.HomeStats
import com.squeezecoin.pandorashield.data.ReceiptEntity
import org.junit.Test

class CallScreeningFixTest {
    private val carlos = ContactNameRecord(1, "Carlos Rivera", listOf("+1 754 236 9166"))

    @Test
    fun statusBannersAreNotIncomingCalls() {
        assertThat(CallStatusFilter.isStatusText("Caller ID Active")).isTrue()
        assertThat(CallStatusFilter.isStatusText("Caller ID")).isTrue()
        assertThat(CallStatusFilter.isStatusText("ongoing call")).isTrue()
        assertThat(CallStatusFilter.isStatusText("Spam protection")).isTrue()
        assertThat(CallStatusFilter.isStatusText("Caller ID was not verified.")).isFalse()
        assertThat(
            VoipCallParser.parse("com.android.phone", "call", "Caller ID Active", "Caller ID"),
        ).isNull()
        assertThat(
            VoipCallParser.parse("com.whatsapp", "call", "Caller ID Active", "ongoing call", callStyle = true),
        ).isNull()
        assertThat(
            VoipCallParser.parse("com.whatsapp", "call", "Carlos Rivera", "Incoming voice call"),
        ).isNotNull()
    }

    @Test
    fun repeatCallerWithinTwoMinutesCollapsesUnlessVerdictChanges() {
        val first = call("a", "VOIP_CALL", "HOLD", "+17542369166", "No contact match.", 1_000)
        val repeat = call("b", "VOIP_CALL", "HOLD", "+1 754 236 9166", "No contact match.", 61_000)
        val later = call("c", "VOIP_CALL", "HOLD", "+17542369166", "No contact match.", 200_000)
        val changed = call("d", "VOIP_CALL", "PASS", "+17542369166", "Matched contact by number.", 70_000)
        val collapsed = CallDedupe.collapse(listOf(first, repeat, later, changed))
        assertThat(collapsed.map { it.receiptId }).containsExactly("c", "d", "b").inOrder()
        assertThat(
            CallDedupe.isDuplicate(repeat.subject, repeat.sourceKind, repeat.gate, repeat.reason, repeat.createdAt, listOf(first)),
        ).isNotNull()
    }

    @Test
    fun savedContactMatchesByNumberOrUniqueName() {
        val byNumber = ContactResolver.resolve("+17542369166", "+17542369166", listOf(carlos))
        val byName = ContactResolver.resolve("Carlos Rivera", null, listOf(carlos))
        val miss = ContactResolver.resolve("Unknown", null, listOf(carlos))
        assertThat(byNumber.matched).isTrue()
        assertThat(byNumber.reason).isEqualTo("Matched contact by number")
        assertThat(byNumber.displayName).isEqualTo("Carlos Rivera")
        assertThat(byName.matched).isTrue()
        assertThat(byName.reason).isEqualTo("Matched by display name only")
        assertThat(miss.matched).isFalse()
        assertThat(miss.reason).isEqualTo("No contact match")
    }

    @Test
    fun storedRowsAreReevaluatedAndStatusRowsDropped() {
        val rows = listOf(
            call("status", "VOIP_CALL", "HOLD", "Caller ID Active", "Caller ID Active", 10),
            call("num", "PSTN_CALL", "HOLD", "+17542369166", "Caller ID was not verified.", 20),
            call("name", "VOIP_CALL", "HOLD", "Carlos Rivera", "No phone number was in the notification.", 30),
            call("dup", "PSTN_CALL", "HOLD", "+17542369166", "Caller ID was not verified.", 40),
        )
        val plan = CallHistoryRepair.plan(rows, listOf(carlos))
        assertThat(plan.deleteIds).contains("status")
        assertThat(plan.deleteIds).contains("num")
        val name = plan.updates.first { it.receiptId == "name" }
        val keptNumber = plan.updates.first { it.receiptId == "dup" }
        assertThat(name.gate).isEqualTo("PASS")
        assertThat(name.reason).contains("Matched by display name only")
        assertThat(name.reason).contains("VoIP apps do not expose verified numbers")
        assertThat(keptNumber.gate).isEqualTo("PASS")
        assertThat(keptNumber.subject).isEqualTo("Carlos Rivera")
        assertThat(keptNumber.reason).contains("Matched contact by number")
        assertThat(HomeStats.callLabel(keptNumber)).isEqualTo("Trusted")
        assertThat(HomeStats.callLabel(name)).isEqualTo("In contacts")
        assertThat(HomeStats.callBadge(keptNumber)).isEqualTo("TELECOM · CAN BLOCK")
        assertThat(HomeStats.callBadge(name)).isEqualTo("VOIP-NOTIFY · WARN ONLY")
        assertThat(HomeStats.callMatchReason(keptNumber)).isEqualTo("Matched contact by number")
    }

    @Test
    fun callsListHidesStatusRowsAndCountsCollapsedCalls() {
        val rows = listOf(
            call("status", "VOIP_CALL", "HOLD", "Caller ID Active", "banner", 10),
            call("a", "PSTN_CALL", "HOLD", "+17542369166", "No contact match.", 20),
            call("b", "PSTN_CALL", "HOLD", "+17542369166", "No contact match.", 40),
        )
        val visible = HomeStats.rows(HomeStatKind.CALLS, rows)
        assertThat(visible.map { it.receiptId }).containsExactly("b")
        assertThat(HomeStats.counts(rows).callsScreened).isEqualTo(visible.size.toLong())
    }

    private fun call(
        id: String,
        source: String,
        gate: String,
        subject: String,
        reason: String,
        createdAt: Long,
    ) = ReceiptEntity(
        receiptId = id,
        hash = "h$id",
        kind = "CALL",
        gate = gate,
        pandoraVerdict = gate,
        subject = subject,
        reason = reason,
        headline = if (gate == "PASS") "Trusted" else "Not trusted",
        json = """{"receipt_id":"$id","reason":"$reason"}""",
        createdAt = createdAt,
        sourceKind = source,
        packageName = if (source == "VOIP_CALL") "com.whatsapp" else null,
    )
}
