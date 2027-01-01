package com.squeezecoin.pandorashield.call

import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Test

class DiscordRingTest {
    @Before
    fun reset() {
        VoipRingSession.clear()
    }

    @Test
    fun discordRingOnSocialChannelIsALiveCall() {
        val decision = VoipCallParser.decide(
            VoipNotificationFacts(
                packageName = "com.discord",
                channelId = "social",
                category = "call",
                title = "SqueezeCoin",
                text = "SqueezeCoin is calling you!",
                callPerson = "SqueezeCoin",
                tag = "CALL_RING_dm",
                groupKey = "GROUP_CALL_RING",
                hasAnswerIntent = true,
                hasDeclineIntent = true,
                callType = "0",
                flags = 24,
            ),
        )
        assertThat(decision.notice).isNotNull()
        assertThat(decision.notice!!.missed).isFalse()
        assertThat(decision.notice!!.caller).isEqualTo("SqueezeCoin")
        assertThat(decision.reason).isEqualTo("ringing")
        assertThat(CallAlert.voipTitle(false, false, "Discord")).isEqualTo("Not trusted")
        assertThat(CallAlert.voipBody("Discord", decision.notice!!.caller)).isEqualTo("Discord · SqueezeCoin")
        assertThat(VoipCallParser.usableCaller("SqueezeCoin is calling you!", "Discord")).isEqualTo("SqueezeCoin")
    }

    @Test
    fun discordRingThenMissedUpdatesTheSameSession() {
        val ring = VoipRingSession.open("com.discord", "CALL_RING|0", "SqueezeCoin", missed = false, now = 1_000)
        val missed = VoipRingSession.update(ring, "SqueezeCoin", "receipt-discord", missed = true)
        assertThat(missed.alertId).isEqualTo(ring.alertId)
        assertThat(missed.receiptId).isEqualTo("receipt-discord")
        assertThat(missed.missed).isTrue()
        assertThat(missed.caller).isEqualTo("SqueezeCoin")
        VoipRingSession.close("com.discord")
        assertThat(VoipRingSession.current("com.discord", 2_000)).isNull()
        val redial = VoipRingSession.open("com.discord", "CALL_RING|0", "SqueezeCoin", missed = false, now = 3_000)
        assertThat(redial.alertId).isNotEqualTo(ring.alertId)
        assertThat(CallAlert.voipTitle(true, false, "Discord")).isEqualTo("Discord missed call")
    }

    @Test
    fun callPostedLogCoversCategoryAndCallRingTag() {
        assertThat(VoipCallParser.isCallPosted("call", null)).isTrue()
        assertThat(VoipCallParser.isCallPosted("msg", "CALL_RING_1")).isTrue()
        assertThat(VoipCallParser.isCallPosted("msg", "chat")).isFalse()
    }
}
