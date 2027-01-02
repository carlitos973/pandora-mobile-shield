package com.squeezecoin.pandorashield.call

import com.google.common.truth.Truth.assertThat
import com.squeezecoin.pandorashield.data.HomeStats
import com.squeezecoin.pandorashield.data.ReceiptEntity
import com.squeezecoin.pandorashield.engine.GateVerdict
import org.junit.Test

class CellularScreeningTest {
    private val carlos = ContactNameRecord(
        contactId = 1,
        displayName = "Carlos Rivera",
        numbers = listOf("(754) 236-9166"),
    )

    @Test
    fun e164CallerSavedAsNationalNumberIsTrustedAndQuiet() {
        val number = CellularScreening.numberFromHandle("+17542369166")
        val judged = CellularScreening.judge(
            number = number,
            contacts = listOf(carlos),
            decisionGate = GateVerdict.HOLD,
            decisionHeadline = "Not trusted",
            decisionReason = "Caller ID was not verified (STIR/SHAKEN), or verification is unavailable.",
        )
        assertThat(judged.contactName).isEqualTo("Carlos Rivera")
        assertThat(judged.trusted).isTrue()
        assertThat(judged.quiet).isTrue()
        assertThat(judged.result.gate).isEqualTo(GateVerdict.PASS)
        assertThat(judged.result.headline).isEqualTo("Trusted")
        assertThat(judged.result.subject).isEqualTo("Carlos Rivera")
        assertThat(judged.result.reason).contains("Contact number match")
    }

    @Test
    fun phoneLookupNameAlsoMarksTheSavedCallerTrusted() {
        val judged = CellularScreening.judge(
            number = "+17542369166",
            contacts = emptyList(),
            decisionGate = GateVerdict.HOLD,
            decisionHeadline = "Not trusted",
            decisionReason = "Caller ID was not verified.",
            phoneLookupName = "Carlos Rivera",
        )
        assertThat(judged.trusted).isTrue()
        assertThat(judged.quiet).isTrue()
    }

    @Test
    fun screenedCellularCallMovesHomeCountFrom26To27() {
        val before = (1..26).map { index ->
            receipt("old-$index", "Caller $index", index.toLong())
        }
        assertThat(HomeStats.counts(before).callsScreened).isEqualTo(26)
        val judged = CellularScreening.judge(
            number = "+17542369166",
            contacts = listOf(carlos),
            decisionGate = GateVerdict.HOLD,
            decisionHeadline = "Not trusted",
            decisionReason = "Caller ID was not verified.",
        )
        val screened = receipt("new-27", judged.result.subject, 100).copy(
            gate = judged.result.gate.name,
            reason = judged.result.reason,
            headline = judged.result.headline,
        )
        assertThat(judged.trusted).isTrue()
        assertThat(judged.contactName).isEqualTo("Carlos Rivera")
        assertThat(HomeStats.counts(before + screened).callsScreened).isEqualTo(27)
    }

    @Test
    fun eachCellularScreenAddsAVisibleCallRow() {
        val first = receipt("call-1", "Carlos Rivera", 1_000)
        val second = receipt("call-2", "Carlos Rivera", 90_000)
        assertThat(CellularCallLedger.sameRingRebound(first, "Carlos Rivera", 1_500)).isTrue()
        assertThat(CellularCallLedger.sameRingRebound(first, "Carlos Rivera", 90_000)).isFalse()
        val before = HomeStats.counts(listOf(first)).callsScreened
        val after = HomeStats.counts(listOf(first, second)).callsScreened
        assertThat(after).isEqualTo(before + 1)
        assertThat(HomeStats.counts(listOf(first, second)).callsScreened).isEqualTo(2)
    }

    private fun receipt(id: String, subject: String, createdAt: Long) = ReceiptEntity(
        receiptId = id,
        hash = "h$id",
        kind = "CALL",
        gate = "PASS",
        pandoraVerdict = "PASS",
        subject = subject,
        reason = "Contact number match. Saved contact.",
        headline = "Trusted",
        json = "{}",
        createdAt = createdAt,
        sourceKind = "PSTN_CALL",
    )
}
