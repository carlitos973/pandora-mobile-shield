package com.squeezecoin.pandorashield.call

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class VoipV4o5Test {
    @Test
    fun instagramDirectMessageIsNotACall() {
        val dm = VoipCallParser.decide(
            VoipNotificationFacts(
                packageName = "com.instagram.android",
                channelId = "ig_direct",
                category = "msg",
                title = "Instagram",
                text = "Sent a message",
                tag = "direct|12345",
                hasFullScreenIntent = true,
            ),
        )
        assertThat(dm.notice).isNull()
        assertThat(dm.reason).isEqualTo("instagram or messenger dm")
        assertThat(
            VoipCallParser.parse(
                packageName = "com.instagram.android",
                category = "msg",
                title = "Instagram",
                text = "Sent a message",
                channelId = "ig_direct",
                tag = "direct|12345",
            ),
        ).isNull()
    }

    @Test
    fun instagramAndMessengerCallsStillCountWhenCategoryCallStyleOrCallChannel() {
        val igCall = VoipCallParser.decide(
            VoipNotificationFacts(
                packageName = "com.instagram.android",
                channelId = "ig_rtc_calls",
                category = "call",
                title = "Maya Chen",
                text = "Incoming video call",
                callStyle = true,
            ),
        )
        assertThat(igCall.notice).isNotNull()
        assertThat(igCall.notice!!.app).isEqualTo("Instagram")
        assertThat(igCall.notice!!.caller).isEqualTo("Maya Chen")

        val messengerDm = VoipCallParser.decide(
            VoipNotificationFacts(
                packageName = "com.facebook.orca",
                channelId = "messenger_thread",
                category = "msg",
                title = "Alex Rivera",
                text = "See you at 6",
                tag = "direct|99",
            ),
        )
        assertThat(messengerDm.notice).isNull()

        val messengerCall = VoipCallParser.decide(
            VoipNotificationFacts(
                packageName = "com.facebook.orca",
                channelId = "messenger_orca_call",
                category = "call",
                title = "Alex Rivera",
                text = "Incoming call",
                callStyle = true,
            ),
        )
        assertThat(messengerCall.notice).isNotNull()
        assertThat(messengerCall.notice!!.app).isEqualTo("Messenger")
    }
}
