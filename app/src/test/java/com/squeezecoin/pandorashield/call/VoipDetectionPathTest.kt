package com.squeezecoin.pandorashield.call

import com.google.common.truth.Truth.assertThat
import com.squeezecoin.pandorashield.data.ReceiptEntity
import org.junit.Test

class VoipDetectionPathTest {
    @Test
    fun telegramChannelAndRemoteViewsYieldCaller() {
        val decision = VoipCallParser.decide(
            VoipNotificationFacts(
                packageName = "org.telegram.messenger",
                channelId = "incoming_calls_3",
                category = null,
                title = "",
                text = null,
                remoteText = "Carlos Rivera\nIncoming call",
                hasFullScreenIntent = true,
                ongoing = true,
            ),
        )
        assertThat(decision.notice).isNotNull()
        assertThat(decision.notice!!.app).isEqualTo("Telegram")
        assertThat(decision.notice!!.caller).isEqualTo("Carlos Rivera")
        assertThat(decision.reason).isEqualTo("ringing")
        assertThat(CallAlert.voipBody("Telegram", decision.notice!!.caller)).isEqualTo("Telegram · Carlos Rivera")
    }

    @Test
    fun telegramEmptyExtrasFallBackToUnknownCaller() {
        val decision = VoipCallParser.decide(
            VoipNotificationFacts(
                packageName = "org.telegram.messenger",
                channelId = "incoming_calls",
                title = "",
                text = "",
                shortcutLabel = null,
            ),
        )
        assertThat(decision.notice).isNotNull()
        assertThat(decision.notice!!.caller).isEqualTo("Unknown caller")
        assertThat(CallAlert.NOT_TRUSTED).isEqualTo("Not trusted")
        assertThat(CallAlert.voipBody("Telegram", "Unknown caller")).isEqualTo("Telegram · Unknown caller")
    }

    @Test
    fun telegramMissedCallMessagingStyleIsAFallback() {
        val decision = VoipCallParser.decide(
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
        assertThat(decision.notice).isNotNull()
        assertThat(decision.notice!!.missed).isTrue()
        assertThat(decision.notice!!.caller).isEqualTo("Unknown caller")
        assertThat(decision.reason).isEqualTo("missed-call fallback")
    }

    @Test
    fun discordCallChannelAndMissedCallAreDetected() {
        val ringing = VoipCallParser.decide(
            VoipNotificationFacts(
                packageName = "com.discord",
                channelId = "calls",
                title = "Incoming call",
                text = "Riley",
                hasFullScreenIntent = true,
            ),
        )
        val missed = VoipCallParser.decide(
            VoipNotificationFacts(
                packageName = "com.discord",
                category = "msg",
                text = "Missed call",
            ),
        )
        assertThat(ringing.notice!!.caller).isEqualTo("Riley")
        assertThat(missed.notice!!.missed).isTrue()
        assertThat(missed.notice!!.app).isEqualTo("Discord")
    }

    @Test
    fun signalMessengerGoogleVoiceAndSimplexUseTheSameSignals() {
        val signal = VoipCallParser.decide(
            VoipNotificationFacts("org.thoughtcrime.securesms", channelId = "calling", remoteText = "Maya Chen"),
        )
        val messenger = VoipCallParser.decide(
            VoipNotificationFacts(
                "com.facebook.orca",
                channelId = "messenger_orca_call",
                category = "call",
                hasFullScreenIntent = true,
                title = "Jordan is calling",
                callStyle = true,
            ),
        )
        val voice = VoipCallParser.decide(
            VoipNotificationFacts("com.google.android.apps.googlevoice", category = "call", title = "+1 754 236 9166"),
        )
        val simplex = VoipCallParser.decide(
            VoipNotificationFacts("chat.simplex.app", channelId = "simplex_call", text = "Incoming call", callPerson = "Alex"),
        )
        assertThat(signal.notice!!.caller).isEqualTo("Maya Chen")
        assertThat(messenger.notice!!.caller).isEqualTo("Jordan")
        assertThat(voice.notice!!.app).isEqualTo("Google Voice")
        assertThat(simplex.notice!!.app).isEqualTo("SimpleX")
        assertThat(simplex.notice!!.caller).isEqualTo("Alex")
    }

    @Test
    fun systemDialerIsExcludedFromVoipParsing() {
        val decision = VoipCallParser.decide(
            VoipNotificationFacts(
                packageName = "com.android.dialer",
                category = "call",
                title = "Carlos Rivera",
                text = "Incoming call",
                callStyle = true,
            ),
        )
        assertThat(decision.notice).isNull()
        assertThat(decision.reason).isEqualTo("system dialer excluded")
        assertThat(VoipCallParser.isSystemDialer("com.google.android.dialer")).isTrue()
        assertThat(VoipCallParser.isSystemDialer("com.motorola.dialer")).isTrue()
        assertThat(VoipCallParser.isSystemDialer("com.samsung.android.incallui")).isTrue()
        assertThat(VoipCallParser.parse("com.whatsapp", "call", "Mom", "Incoming voice call")).isNotNull()
    }

    @Test
    fun storedDialerVoipRowsAreDroppedOnRepair() {
        val row = ReceiptEntity(
            receiptId = "dialer",
            hash = "h",
            kind = "CALL",
            gate = "HOLD",
            pandoraVerdict = "WATCH",
            subject = "Carlos Rivera",
            reason = "No contact match. com.android.dialer call from Carlos Rivera",
            headline = "VoIP call warning",
            json = "{}",
            sourceKind = "VOIP_CALL",
            packageName = "com.android.dialer",
        )
        val plan = CallHistoryRepair.plan(listOf(row), emptyList())
        assertThat(plan.deleteIds).contains("dialer")
    }

    @Test
    fun opaqueTelegramShortcutIsNotACallerName() {
        assertThat(VoipCallParser.shortcutCaller("ndid_7103094459", null)).isNull()
        assertThat(VoipCallParser.shortcutCaller("chat", "Carlos Rivera")).isEqualTo("Carlos Rivera")
    }

    @Test
    fun nekogramAndChallegramAreTelegram() {
        assertThat(VoipCallParser.appName("tw.nekomimi.nekogram")).isEqualTo("Telegram")
        assertThat(VoipCallParser.appName("org.thunderdog.challegram")).isEqualTo("Telegram")
    }
}
