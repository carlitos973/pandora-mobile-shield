package com.squeezecoin.pandorashield.call

import com.google.common.truth.Truth.assertThat
import com.squeezecoin.pandorashield.data.HomeStatKind
import com.squeezecoin.pandorashield.data.HomeStats
import com.squeezecoin.pandorashield.data.ReceiptEntity
import org.junit.Test

class CallJunkRowTest {
    private val discordChannel = "Made by Jimbob #💬 | general: EzekielZachary"
    private val telegramUnknown = "Unknown caller"

    @Test
    fun discordChannelMessageAndTelegramUnknownCallerAreNotCalls() {
        assertThat(CallJunkFilter.isNotACall(discordChannel)).isTrue()
        assertThat(CallJunkFilter.isDiscordChannelMessage(discordChannel)).isTrue()
        assertThat(CallJunkFilter.isNotACall(telegramUnknown)).isFalse()
        assertThat(CallJunkFilter.isNotACall("3 new messages from 3 chats")).isTrue()
        assertThat(
            VoipCallParser.parse("com.discord", "msg", discordChannel, "hello"),
        ).isNull()
        assertThat(
            VoipCallParser.decide(
                VoipNotificationFacts(
                    packageName = "com.discord",
                    category = "msg",
                    title = discordChannel,
                    text = "server message",
                ),
            ).notice,
        ).isNull()
        assertThat(
            VoipCallParser.decide(
                VoipNotificationFacts(
                    packageName = "com.discord",
                    category = "call",
                    title = discordChannel,
                    text = "general",
                ),
            ).notice,
        ).isNull()
        assertThat(
            VoipCallParser.parse("org.telegram.messenger", "msg", telegramUnknown, "3 new messages from 3 chats"),
        ).isNull()
    }

    @Test
    fun upgradePurgesJunkRowsAndCounterEqualsVisibleCalls() {
        val rows = listOf(
            call("discord-junk", "com.discord", discordChannel, "No contact match.", 15_08),
            call("tg-junk", "org.telegram.messenger", telegramUnknown, "No contact match.", 14_38),
            call("summary", "org.telegram.messenger", "3 new messages from 3 chats", "chat summary", 14_39),
            call("real", "com.whatsapp", "Carlos Rivera", "Matched by display name only.", 16_00, gate = "PASS"),
            legacyUnknownApp(),
        )
        assertThat(HomeStats.isCall(rows[0])).isFalse()
        assertThat(HomeStats.isCall(rows[1])).isTrue()
        val plan = CallHistoryRepair.plan(rows, emptyList())
        assertThat(plan.deleteIds).containsAtLeast("discord-junk", "summary")
        assertThat(plan.deleteIds).doesNotContain("tg-junk")
        assertThat(plan.deleteIds).doesNotContain("real")
        assertThat(plan.deleteIds).doesNotContain("legacy-app")
        val keptLegacy = plan.updates.first { it.receiptId == "legacy-app" }
        assertThat(keptLegacy.headline).isEqualTo("Old build row")
        assertThat(HomeStats.callLabel(keptLegacy)).isEqualTo("Old build row")
        assertThat(HomeStats.callLabel(keptLegacy)).isNotEqualTo("Not trusted")

        val after = rows.filter { it.receiptId !in plan.deleteIds }.map { row ->
            plan.updates.firstOrNull { it.receiptId == row.receiptId } ?: row
        }
        val visible = HomeStats.rows(HomeStatKind.CALLS, after)
        assertThat(visible.map { it.receiptId }).containsExactly("real", "tg-junk", "legacy-app")
        assertThat(HomeStats.counts(after).callsScreened).isEqualTo(visible.size.toLong())
        assertThat(HomeStats.counts(after).callsScreened).isEqualTo(3)
        assertThat(visible.none { it.subject == discordChannel }).isTrue()
        assertThat(visible.any { it.receiptId == "tg-junk" }).isTrue()
    }

    private fun call(
        id: String,
        pkg: String,
        subject: String,
        reason: String,
        createdAt: Long,
        gate: String = "HOLD",
    ) = ReceiptEntity(
        receiptId = id,
        hash = "h$id",
        kind = "CALL",
        gate = gate,
        pandoraVerdict = gate,
        subject = subject,
        reason = reason,
        headline = if (gate == "PASS") "Trusted" else "Not trusted",
        json = "{}",
        createdAt = createdAt,
        sourceKind = "VOIP_CALL",
        packageName = pkg,
    )

    private fun legacyUnknownApp() = ReceiptEntity(
        receiptId = "legacy-app",
        hash = "h",
        kind = "CALL",
        gate = "HOLD",
        pandoraVerdict = "WATCH",
        subject = "Unknown",
        reason = "No contact match.",
        headline = "VoIP call warning",
        json = "{}",
        createdAt = 12_31,
        sourceKind = "VOIP_CALL",
        packageName = null,
    )
}
