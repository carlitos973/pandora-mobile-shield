package com.squeezecoin.pandorashield.call

import com.google.common.truth.Truth.assertThat
import com.squeezecoin.pandorashield.data.HomeStats
import com.squeezecoin.pandorashield.data.ReceiptEntity
import com.squeezecoin.pandorashield.data.ReceiptFeed
import com.squeezecoin.pandorashield.engine.GateVerdict
import org.junit.Test

class CallReceiptCopyTest {
    @Test
    fun namedTelegramCallerIsNotDescribedAsWithheld() {
        val reason = VoipCallCopy.reason(
            app = "Telegram",
            caller = "Squeeze Coin",
            number = null,
            matched = false,
            matchReason = "No contact match",
        )
        assertThat(reason).isEqualTo("Telegram call from Squeeze Coin. Not in your contacts.")
        assertThat(reason).doesNotContain("Caller ID withheld")
        assertThat(reason).doesNotContain("OTP-bot")
        assertThat(VoipCallCopy.decisionNumber("Squeeze Coin", null, "Telegram")).isNull()
    }

    @Test
    fun cellularScreenWritesItsOwnTimedReceiptAndCount() {
        val judged = CellularScreening.judge(
            number = "+17542369166",
            contacts = listOf(ContactNameRecord(1, "Carlos Rivera", listOf("7542369166"))),
            decisionGate = GateVerdict.HOLD,
            decisionHeadline = "Not trusted",
            decisionReason = "Caller ID was not verified.",
        )
        val cellular = receipt(
            id = "PBM-CELL",
            source = "PSTN_CALL",
            gate = judged.result.gate.name,
            subject = judged.result.subject,
            reason = judged.result.reason,
            createdAt = 21_32,
            dedupe = "PSTN|+17542369166|2132",
        )
        val telegramEarlier = receipt(
            id = "PBM-640A98E145AA",
            source = "VOIP_CALL",
            gate = "HOLD",
            subject = "Squeeze Coin",
            reason = "Telegram call from Squeeze Coin. Not in your contacts.",
            createdAt = 21_35,
            dedupe = "VOIP|org.telegram.messenger|ring-a|2135|4102",
        )
        val telegramLater = telegramEarlier.copy(
            receiptId = "PBM-F76B4BBF469C",
            createdAt = 21_38,
            dedupeKey = "VOIP|org.telegram.messenger|ring-b|2138|4103",
        )
        assertThat(cellular.sourceKind).isEqualTo("PSTN_CALL")
        assertThat(cellular.subject).isEqualTo("Carlos Rivera")
        assertThat(cellular.reason).contains("Contact number match")
        assertThat(cellular.reason).contains("+17542369166")
        assertThat(cellular.gate).isEqualTo("PASS")
        assertThat(cellular.createdAt).isEqualTo(21_32)
        val rows = listOf(cellular, telegramEarlier, telegramLater)
        assertThat(HomeStats.counts(rows).callsScreened).isEqualTo(3)
        assertThat(rows.map { it.createdAt }).containsExactly(21_32L, 21_35L, 21_38L)
        assertThat(telegramEarlier.dedupeKey).isNotEqualTo(telegramLater.dedupeKey)
    }

    @Test
    fun allFeedIncludesTrustedDiscordFriend() {
        val friend = receipt(
            id = "discord-friend",
            source = "VOIP_CALL",
            gate = "PASS",
            subject = "SqueezeCoin",
            reason = "Discord friend (DM call rang)",
            createdAt = 10,
            dedupe = "VOIP|com.discord|CALL_RING|10|4101",
            headline = "Trusted · Discord friend · SqueezeCoin",
        )
        val flagged = ReceiptFeed.visible(listOf(friend), showAll = false)
        val all = ReceiptFeed.visible(listOf(friend), showAll = true)
        assertThat(flagged).isEmpty()
        assertThat(all.map { it.receiptId }).containsExactly("discord-friend")
        assertThat(HomeStats.callLabel(friend)).isEqualTo("Trusted")
    }

    private fun receipt(
        id: String,
        source: String,
        gate: String,
        subject: String,
        reason: String,
        createdAt: Long,
        dedupe: String,
        headline: String = if (gate == "PASS") "Trusted" else "VoIP call warning",
    ) = ReceiptEntity(
        receiptId = id,
        hash = "h$id",
        kind = "CALL",
        gate = gate,
        pandoraVerdict = if (gate == "PASS") "PASS" else "WATCH",
        subject = subject,
        reason = reason,
        headline = headline,
        json = "{}",
        createdAt = createdAt,
        sourceKind = source,
        flagged = gate != "PASS",
        dedupeKey = dedupe,
        packageName = if (source == "VOIP_CALL") "org.telegram.messenger" else null,
    )
}
