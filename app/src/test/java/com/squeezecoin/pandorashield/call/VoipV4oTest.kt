package com.squeezecoin.pandorashield.call

import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Test

class VoipV4oTest {
    @Before
    fun reset() {
        VoipRingSession.clear()
    }

    @Test
    fun telegramHangupThenUnknownMissedAndChatSummaryStayOneRow() {
        val ring = VoipCallParser.decide(
            VoipNotificationFacts(
                packageName = "org.telegram.messenger",
                channelId = "incoming_calls40",
                category = "call",
                title = "Squeeze Coin",
                text = "Incoming call",
                hasFullScreenIntent = true,
            ),
        )
        assertThat(ring.notice!!.caller).isEqualTo("Squeeze Coin")
        val opened = VoipRingSession.accept("org.telegram.messenger", "ring-key", ring.notice!!.caller, missed = false, now = 1_000)
        VoipRingSession.update(opened.state, "Squeeze Coin", "receipt-telegram", missed = false)
        VoipRingSession.close("org.telegram.messenger", now = 2_000)

        val missed = VoipCallParser.decide(
            VoipNotificationFacts(
                packageName = "org.telegram.messenger",
                channelId = "Other3",
                category = "msg",
                template = "android.app.Notification\$MessagingStyle",
                title = "",
                text = "Missed Call",
                messagingTexts = listOf("Missed Call"),
                ticker = "Missed Call",
            ),
        )
        assertThat(missed.notice).isNotNull()
        assertThat(missed.notice!!.missed).isTrue()
        assertThat(missed.notice!!.caller).isEqualTo("Unknown caller")

        val summary = VoipCallParser.decide(
            VoipNotificationFacts(
                packageName = "org.telegram.messenger",
                channelId = "0channel_private",
                category = "msg",
                template = "android.app.Notification\$InboxStyle",
                title = "3 new messages from 3 chats",
                text = "Missed Call",
                flags = VoipCallParser.FLAG_GROUP_SUMMARY,
                messagingTexts = listOf("Missed Call"),
            ),
        )
        assertThat(summary.notice).isNull()
        assertThat(summary.reason).isEqualTo("chat summary")
        assertThat(VoipCallParser.usableCaller("3 new messages from 3 chats", "Telegram")).isNull()

        val reused = VoipRingSession.accept(
            "org.telegram.messenger",
            "missed-key",
            missed.notice!!.caller,
            missed = true,
            now = 3_000,
        )
        assertThat(reused.created).isFalse()
        assertThat(reused.state.alertId).isEqualTo(opened.state.alertId)
        assertThat(reused.state.receiptId).isEqualTo("receipt-telegram")
        assertThat(reused.state.caller).isEqualTo("Squeeze Coin")
        val again = VoipRingSession.accept("org.telegram.messenger", "missed-key", "Unknown caller", missed = true, now = 3_100)
        assertThat(again.created).isFalse()
        assertThat(again.state.alertId).isEqualTo(opened.state.alertId)
        assertThat(CallAlert.missedLabel("Telegram", reused.state.caller)).isEqualTo("Telegram missed call · Squeeze Coin")
    }

    @Test
    fun discordMissedUpdatesOnTheSameTagStayOneRow() {
        val ring = VoipRingSession.accept("com.discord", "0|CALL_RING_dm", "SqueezeCoin", missed = false, now = 1_000)
        VoipRingSession.update(ring.state, "SqueezeCoin", "receipt-discord", missed = false)
        val alertIds = mutableSetOf(ring.state.alertId)
        var rows = 1
        repeat(6) { index ->
            val missed = VoipCallParser.decide(
                VoipNotificationFacts(
                    packageName = "com.discord",
                    channelId = "social",
                    category = "call",
                    title = "SqueezeCoin",
                    text = "Missed call",
                    callPerson = "SqueezeCoin",
                    tag = "CALL_RING_dm",
                    groupKey = "GROUP_CALL_RING",
                    flags = 131096,
                    isDm = true,
                ),
            )
            assertThat(missed.notice!!.missed).isTrue()
            val accepted = VoipRingSession.accept(
                "com.discord",
                "0|CALL_RING_dm",
                missed.notice!!.caller,
                missed = true,
                now = 2_000L + index,
            )
            if (accepted.created) rows += 1
            alertIds += accepted.state.alertId
            VoipRingSession.update(accepted.state, "SqueezeCoin", "receipt-discord", missed = true)
        }
        assertThat(rows).isEqualTo(1)
        assertThat(alertIds).containsExactly(ring.state.alertId)
        assertThat(VoipRingSession.current("com.discord", 3_000)?.receiptId).isEqualTo("receipt-discord")
    }

    @Test
    fun redialFromADifferentCallerDoesNotReuseThePriorRow() {
        val first = VoipRingSession.accept("org.telegram.messenger", "ring-a", "Squeeze Coin", missed = false, now = 1_000)
        VoipRingSession.update(first.state, "Squeeze Coin", "receipt-a", missed = false)
        VoipRingSession.close("org.telegram.messenger", now = 2_000)
        val second = VoipRingSession.accept("org.telegram.messenger", "ring-b", "Other Caller", missed = false, now = 3_000)
        assertThat(second.created).isTrue()
        assertThat(second.state.alertId).isNotEqualTo(first.state.alertId)
        assertThat(second.state.caller).isEqualTo("Other Caller")
        assertThat(second.state.receiptId).isNull()
    }

    @Test
    fun sameCallerRedialAfterEndStartsANewRow() {
        val first = VoipRingSession.accept("org.telegram.messenger", "ring-a", "Squeeze Coin", missed = false, now = 1_000)
        VoipRingSession.update(first.state, "Squeeze Coin", "receipt-a", missed = false)
        VoipRingSession.close("org.telegram.messenger", now = 2_000)
        val again = VoipRingSession.accept("org.telegram.messenger", "ring-a2", "Squeeze Coin", missed = false, now = 3_000)
        assertThat(again.created).isTrue()
        assertThat(again.state.alertId).isNotEqualTo(first.state.alertId)
        assertThat(again.state.receiptId).isNull()
    }

    @Test
    fun missedPromotionKeepsTheRingWhenReceiptIdIsStillNull() {
        val ring = VoipRingSession.accept("org.telegram.messenger", "ring-a", "Squeeze Coin", missed = false, now = 1_000)
        VoipRingSession.close("org.telegram.messenger", now = 2_000)
        val missed = VoipRingSession.accept("org.telegram.messenger", "missed-a", "Unknown caller", missed = true, now = 3_000)
        assertThat(missed.created).isFalse()
        assertThat(missed.state.alertId).isEqualTo(ring.state.alertId)
        assertThat(missed.state.caller).isEqualTo("Squeeze Coin")
    }

    @Test
    fun ringingNotificationAfterRemovalStartsANewSession() {
        val first = VoipRingSession.accept("com.discord", "0|CALL_RING_dm", "SqueezeCoin", missed = false, now = 1_000)
        VoipRingSession.update(first.state, "SqueezeCoin", "receipt-1", missed = true)
        VoipRingSession.close("com.discord", now = 2_000)
        val redial = VoipRingSession.accept("com.discord", "0|CALL_RING_dm", "SqueezeCoin", missed = false, now = 3_000)
        assertThat(redial.created).isTrue()
        assertThat(redial.state.alertId).isNotEqualTo(first.state.alertId)
    }
}
