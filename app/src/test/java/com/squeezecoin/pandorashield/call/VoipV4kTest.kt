package com.squeezecoin.pandorashield.call

import com.google.common.truth.Truth.assertThat
import com.squeezecoin.pandorashield.data.ReceiptEntity
import org.junit.Before
import org.junit.Test

class VoipV4kTest {
    @Before
    fun reset() {
        VoipRingSession.clear()
    }

    @Test
    fun callerNamePrefersTitleAndRejectsAppLabel() {
        val named = VoipCallParser.decide(
            VoipNotificationFacts(
                packageName = "org.telegram.messenger",
                channelId = "incoming_calls40",
                category = "call",
                title = "Squeeze Coin",
                text = "Incoming call",
                hasFullScreenIntent = true,
            ),
        )
        val appLabel = VoipCallParser.decide(
            VoipNotificationFacts(
                packageName = "org.telegram.messenger",
                channelId = "incoming_calls40",
                category = "call",
                title = "Telegram",
                text = "Incoming call",
                conversationName = "Squeeze Coin",
                hasFullScreenIntent = true,
            ),
        )
        assertThat(named.notice!!.caller).isEqualTo("Squeeze Coin")
        assertThat(named.notice!!.missed).isFalse()
        assertThat(appLabel.notice!!.caller).isNotEqualTo("Squeeze Coin")
        assertThat(VoipCallParser.isAppLabel("Telegram", "Telegram")).isTrue()
        assertThat(CallAlert.voipTitle(missed = false, inContacts = false, app = "Telegram")).isEqualTo("Not trusted")
        assertThat(CallAlert.voipBody("Telegram", "Squeeze Coin")).isEqualTo("Telegram · Squeeze Coin")
    }

    @Test
    fun ringingTelegramIsNotAMissedCall() {
        val decision = VoipCallParser.decide(
            VoipNotificationFacts(
                packageName = "org.telegram.messenger",
                channelId = "incoming_calls40",
                category = "call",
                title = "Squeeze Coin",
                text = "Incoming call",
                hasFullScreenIntent = true,
                flags = 0,
            ),
        )
        assertThat(decision.reason).isEqualTo("ringing")
        assertThat(decision.notice!!.missed).isFalse()
        assertThat(CallAlert.voipTitle(decision.notice!!.missed, false, "Telegram")).isEqualTo("Not trusted")
    }

    @Test
    fun onlyMissedCallTextUsesMissedTitle() {
        val missed = VoipCallParser.decide(
            VoipNotificationFacts(
                packageName = "org.telegram.messenger",
                category = "msg",
                text = "Missed Call",
            ),
        )
        assertThat(missed.notice!!.missed).isTrue()
        assertThat(CallAlert.voipTitle(true, false, "Telegram")).isEqualTo("Telegram missed call")
        assertThat(CallAlert.voipTitle(false, true, "Telegram")).isEqualTo("Trusted")
    }

    @Test
    fun ringSessionKeepsOneAlertAndUpgradesUnknownCaller() {
        val first = VoipRingSession.open("org.telegram.messenger", "key-1", "Unknown caller", missed = false, now = 1_000)
        val again = VoipRingSession.open("org.telegram.messenger", "key-1", "Telegram", missed = false, now = 2_000)
        assertThat(again.alertId).isEqualTo(first.alertId)
        assertThat(VoipRingSession.betterName("Unknown caller", "Squeeze Coin", "org.telegram.messenger")).isTrue()
        assertThat(VoipRingSession.betterName("Squeeze Coin", "Unknown caller", "org.telegram.messenger")).isFalse()
        assertThat(VoipRingSession.betterName("Telegram", "Squeeze Coin", "org.telegram.messenger")).isTrue()
        val updated = VoipRingSession.update(again, "Squeeze Coin", "receipt-1", missed = false)
        assertThat(updated.caller).isEqualTo("Squeeze Coin")
        assertThat(updated.alertId).isEqualTo(first.alertId)
    }

    @Test
    fun sameLiveRingRowsShareOneDedupeKey() {
        val rows = listOf(
            call("u", "Unknown caller", 1_000, "org.telegram.messenger|4101|HOLD"),
            call("n", "Squeeze Coin", 3_000, "org.telegram.messenger|4101|HOLD"),
        )
        val collapsed = CallDedupe.collapse(rows)
        assertThat(collapsed).hasSize(1)
    }

    @Test
    fun alertsNeverLoopOrStayOngoing() {
        assertThat(VoipAlertPolicy.TIMEOUT_MS).isEqualTo(60_000L)
        assertThat(VoipAlertPolicy.ONLY_ALERT_ONCE).isTrue()
        assertThat(VoipAlertPolicy.ONGOING).isFalse()
        assertThat(VoipAlertPolicy.FULL_SCREEN_INTENT).isFalse()
        assertThat(VoipAlertPolicy.INSISTENT).isFalse()
    }

    private fun call(id: String, subject: String, createdAt: Long, dedupeKey: String? = null) = ReceiptEntity(
        receiptId = id,
        hash = "h$id",
        kind = "CALL",
        gate = "HOLD",
        pandoraVerdict = "WATCH",
        subject = subject,
        reason = "No contact match.",
        headline = "VoIP call warning",
        json = "{}",
        createdAt = createdAt,
        sourceKind = "VOIP_CALL",
        packageName = "org.telegram.messenger",
        dedupeKey = dedupeKey,
    )
}
