package com.squeezecoin.pandorashield.call

import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Test

class VoipRingLifecycleTest {
    private val telegramRing = VoipNotificationFacts(
        packageName = "org.telegram.messenger",
        channelId = "incoming_calls",
        category = "call",
        template = "android.app.Notification\$CallStyle",
        flags = 128,
        title = "Squeeze Coin",
        text = "Incoming call",
        hasFullScreenIntent = true,
        callStyle = true,
        hasAnswerIntent = true,
        hasDeclineIntent = true,
    )

    @Before
    fun reset() {
        ActiveVoipRings.clear()
        VoipRingSession.clear()
    }

    @Test
    fun telegramCallStyleRingIsNotMissedAndStaysRinging() {
        val decision = VoipCallParser.decide(telegramRing)
        assertThat(decision.notice).isNotNull()
        assertThat(decision.notice!!.missed).isFalse()
        assertThat(decision.notice!!.caller).isEqualTo("Squeeze Coin")
        assertThat(decision.reason).isEqualTo("ringing")
        val shape = shape(telegramRing)
        assertThat(VoipRingLifecycle.isRinging(shape)).isTrue()
        ActiveVoipRings.noteRinging("org.telegram.messenger", "0|org.telegram.messenger|203", "Squeeze Coin", shape)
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
        assertThat(missed.reason).isEqualTo("missed-call fallback")
        assertThat(ActiveVoipRings.holdMissedIfRinging("org.telegram.messenger", missed.notice!!)).isTrue()
        assertThat(ActiveVoipRings.isRinging("org.telegram.messenger")).isTrue()
    }

    @Test
    fun hangupEndsRingBeforeTelegramRemovesTheStaleCallStyle() {
        val key = "0|org.telegram.messenger|203"
        val ringing = shape(telegramRing)
        ActiveVoipRings.noteRinging("org.telegram.messenger", key, "Squeeze Coin", ringing)
        VoipRingSession.accept("org.telegram.messenger", key, "Squeeze Coin", missed = false, now = 1_000)

        // Caller hung up: ringtone stopped, but Telegram left CallStyle id 203 posted.
        assertThat(ActiveVoipRings.isRinging("org.telegram.messenger")).isTrue()
        val pending = ActiveVoipRings.end("org.telegram.messenger", VoipRingLifecycle.AUDIO)
        assertThat(pending).isNull()
        assertThat(ActiveVoipRings.alreadyEnded("org.telegram.messenger", key)).isTrue()
        assertThat(VoipRingLifecycle.isRinging(ringing)).isTrue()

        val updated = ringing.copy(fullScreen = false, text = "Missed Call")
        assertThat(VoipRingLifecycle.updateEndReason(ringing, updated)).isEqualTo(VoipRingLifecycle.UPDATED)
        assertThat(VoipRingLifecycle.endedText("Squeeze Coin", "Missed Call")).isTrue()
    }

    @Test
    fun insistentOrFullScreenClearEndsTheRing() {
        val ringing = VoipRingLifecycle.Shape(
            callStyle = true,
            fullScreen = true,
            flags = 128 or VoipRingLifecycle.FLAG_INSISTENT,
            title = "Squeeze Coin",
            text = "Incoming call",
            category = "call",
        )
        val cleared = ringing.copy(fullScreen = false, flags = 128)
        assertThat(VoipRingLifecycle.updateEndReason(ringing, cleared)).isEqualTo(VoipRingLifecycle.UPDATED)
        val answered = ringing.copy(showChronometer = true)
        assertThat(VoipRingLifecycle.updateEndReason(ringing, answered)).isEqualTo(VoipRingLifecycle.ANSWERED)
    }

    @Test
    fun missedIsAppliedOnlyAfterTheRingHasEnded() {
        val key = "ring-203"
        ActiveVoipRings.noteRinging("org.telegram.messenger", key, "Squeeze Coin", shape(telegramRing))
        val missed = VoipCallNotice("Telegram", "Squeeze Coin", null, true, "org.telegram.messenger", missed = true)
        assertThat(ActiveVoipRings.holdMissedIfRinging("org.telegram.messenger", missed)).isTrue()
        val pending = ActiveVoipRings.onRemoved("org.telegram.messenger", key)
        assertThat(pending).isNotNull()
        assertThat(pending!!.missed).isTrue()
        assertThat(ActiveVoipRings.isRinging("org.telegram.messenger")).isFalse()
    }

    @Test
    fun overlayStaysWhileRingingUntilCapOrEnd() {
        assertThat(RingOverlayClock.stillVisible(0, 2_000, ringing = true, tapped = false)).isTrue()
        assertThat(RingOverlayClock.stillVisible(0, 8_000, ringing = true, tapped = false)).isTrue()
        assertThat(RingOverlayClock.stillVisible(0, 59_000, ringing = true, tapped = false)).isTrue()
        assertThat(RingOverlayClock.stillVisible(0, 60_000, ringing = true, tapped = false)).isFalse()
        assertThat(RingOverlayClock.stillVisible(0, 2_000, ringing = false, tapped = false)).isFalse()
        assertThat(RingOverlayClock.stillVisible(0, 2_000, ringing = true, tapped = true)).isFalse()
    }

    private fun shape(facts: VoipNotificationFacts) = VoipRingLifecycle.Shape(
        callStyle = facts.callStyle || VoipCallParser.isCallStyleTemplate(facts.template),
        fullScreen = facts.hasFullScreenIntent,
        flags = facts.flags,
        title = facts.title,
        text = facts.text,
        hasAnswerIntent = facts.hasAnswerIntent,
        hasDeclineIntent = facts.hasDeclineIntent,
        showChronometer = facts.showChronometer,
        category = facts.category,
    )
}
