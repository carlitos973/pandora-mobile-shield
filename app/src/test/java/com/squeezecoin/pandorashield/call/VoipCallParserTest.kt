package com.squeezecoin.pandorashield.call

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class VoipCallParserTest {
    @Test
    fun whatsappIncomingCallYieldsCallerAndNumber() {
        val notice = VoipCallParser.parse(
            "com.whatsapp",
            "call",
            "Alex Rivera",
            "Incoming voice call +1 415 555 0199",
        )
        assertThat(notice).isNotNull()
        assertThat(notice!!.app).isEqualTo("WhatsApp")
        assertThat(notice.caller).isEqualTo("Alex Rivera")
        assertThat(notice.number).isEqualTo("+14155550199")
    }

    @Test
    fun telegramRingingTextIsDetectedWithoutCallCategory() {
        val notice = VoipCallParser.parse(
            "org.telegram.messenger",
            "msg",
            "Incoming call",
            "Sam is calling you",
        )
        assertThat(notice).isNotNull()
        assertThat(notice!!.app).isEqualTo("Telegram")
        assertThat(notice.caller).isEqualTo("Sam")
    }

    @Test
    fun telegramCallStyleUsesCallerNameTitle() {
        val notice = VoipCallParser.parse(
            packageName = "org.telegram.messenger",
            category = "call",
            title = "Carlos Rivera",
            text = "Incoming call",
            callStyle = true,
            callPerson = "Carlos Rivera",
        )
        assertThat(notice).isNotNull()
        assertThat(notice!!.app).isEqualTo("Telegram")
        assertThat(notice.caller).isEqualTo("Carlos Rivera")
        val contacts = listOf(ContactNameRecord(1, "Carlos Rivera", listOf("+17542369166")))
        assertThat(VoipNameMatch.decide(notice.caller, notice.caller, contacts).inContacts).isTrue()
        assertThat(CallAlert.voipBody(notice.app, "Carlos Rivera")).isEqualTo("Telegram · Carlos Rivera")
    }

    @Test
    fun telegramWebAndChallegramAreTelegram() {
        val web = VoipCallParser.parse("org.telegram.messenger.web", "call", "Maya Chen", "Incoming call", callStyle = true)
        val x = VoipCallParser.parse("org.thunderdog.challegram", "call", "Maya Chen", "Telegram call")
        assertThat(web!!.app).isEqualTo("Telegram")
        assertThat(web.caller).isEqualTo("Maya Chen")
        assertThat(x!!.app).isEqualTo("Telegram")
        assertThat(x.caller).isEqualTo("Maya Chen")
    }

    @Test
    fun unmatchedTelegramCallerStaysNotTrusted() {
        val notice = VoipCallParser.parse("org.telegram.messenger", "call", "Unknown", "Incoming call", callStyle = true)
        assertThat(notice).isNotNull()
        assertThat(notice!!.caller).isEqualTo("Unknown caller")
        val decision = VoipNameMatch.decide(notice.caller, "Incoming call", emptyList())
        assertThat(decision.inContacts).isFalse()
        assertThat(CallAlert.NOT_TRUSTED).isEqualTo("Not trusted")
        assertThat(CallAlert.voipBody("Telegram", notice.caller)).isEqualTo("Telegram · Unknown caller")
    }

    @Test
    fun ordinaryChatMessageIsIgnored() {
        val notice = VoipCallParser.parse(
            "com.whatsapp",
            "msg",
            "Alex Rivera",
            "See you at 6",
        )
        assertThat(notice).isNull()
    }

    @Test
    fun unknownPackageIsIgnoredUnlessCallCategory() {
        assertThat(VoipCallParser.parse("com.example.chat", "msg", "hello", "hello")).isNull()
    }

    @Test
    fun discordCallCategoryIsDetected() {
        val notice = VoipCallParser.parse("com.discord", "call", "Incoming call", "Jordan is calling you")
        assertThat(notice).isNotNull()
        assertThat(notice!!.app).isEqualTo("Discord")
        assertThat(notice.caller).isEqualTo("Jordan")
    }

    @Test
    fun discordIsCallingTitleStripsWrapperBeforeMatch() {
        val notice = VoipCallParser.parse(
            packageName = "com.discord",
            category = null,
            title = "Carlos Rivera is calling",
            text = "Incoming call",
        )
        assertThat(notice).isNotNull()
        assertThat(notice!!.app).isEqualTo("Discord")
        assertThat(notice.caller).isEqualTo("Carlos Rivera")
        val contacts = listOf(ContactNameRecord(1, "Carlos Rivera", listOf("+17542369166")))
        assertThat(VoipNameMatch.decide(notice.caller, "Incoming call", contacts).inContacts).isTrue()
        assertThat(CallAlert.IN_CONTACTS).isEqualTo("In contacts")
        assertThat(CallAlert.voipBody(notice.app, "Carlos Rivera")).isEqualTo("Discord · Carlos Rivera")
    }

    @Test
    fun discordIncomingCallFromPrefixIsStripped() {
        val notice = VoipCallParser.parse("com.discord", "call", "Incoming call from Riley", "Incoming call")
        assertThat(notice!!.caller).isEqualTo("Riley")
        assertThat(VoipNameMatch.decide(notice.caller, null, listOf(ContactNameRecord(2, "Riley", emptyList()))).inContacts).isTrue()
    }

    @Test
    fun unmatchedDiscordCallIsStillANotice() {
        val notice = VoipCallParser.parse("com.discord", "call", "Incoming call", "Incoming call")
        assertThat(notice).isNotNull()
        assertThat(notice!!.caller).isEqualTo("Unknown caller")
        assertThat(VoipNameMatch.decide(notice.caller, null, emptyList()).inContacts).isFalse()
        assertThat(CallAlert.voipBody("Discord", "Unknown caller")).isEqualTo("Discord · Unknown caller")
    }

    @Test
    fun signalMessengerAndGoogleVoiceMatchLikeWhatsapp() {
        val signal = VoipCallParser.parse("org.thoughtcrime.securesms", "call", "Carlos Rivera", "Incoming voice call")
        val messenger = VoipCallParser.parse("com.facebook.orca", "call", "Carlos Rivera is calling", "Incoming call")
        val voice = VoipCallParser.parse("com.google.android.apps.googlevoice", "call", "+1 (754) 236-9166", "Incoming call")
        assertThat(signal!!.caller).isEqualTo("Carlos Rivera")
        assertThat(messenger!!.caller).isEqualTo("Carlos Rivera")
        assertThat(voice!!.caller).isEqualTo("+1 (754) 236-9166")
        assertThat(CallAlert.voipBody(signal.app, signal.caller)).isEqualTo("Signal · Carlos Rivera")
        assertThat(CallAlert.voipBody(messenger.app, messenger.caller)).isEqualTo("Messenger · Carlos Rivera")
        assertThat(CallAlert.voipBody(voice.app, voice.caller)).isEqualTo("Google Voice · +1 (754) 236-9166")
    }

    @Test
    fun missedCallNoticeIsAMissedCallFallback() {
        val notice = VoipCallParser.parse(
            "com.whatsapp",
            "msg",
            "+1 (754) 236-9166",
            "2 missed voice calls",
        )
        assertThat(notice).isNotNull()
        assertThat(notice!!.missed).isTrue()
        assertThat(notice.caller).isEqualTo("+1 (754) 236-9166")
    }

    @Test
    fun callStyleFallbackUsesCategoryAndPackageBelowApi31() {
        val byCategory = VoipCallParser.parse("com.example.voip", "call", "Incoming call", "Pat", callStyle = false)
        val byPackage = VoipCallParser.parse("com.whatsapp", null, "Mom", "Incoming voice call", callStyle = false)
        assertThat(byCategory).isNotNull()
        assertThat(byPackage).isNotNull()
        assertThat(byCategory!!.caller).isEqualTo("Pat")
    }

    @Test
    fun whatsappCallStyleNumberTitleIsAnIncomingCall() {
        val notice = VoipCallParser.parse(
            packageName = "com.whatsapp",
            category = "call",
            title = "+1 (754) 236-9166",
            text = null,
            callStyle = true,
            callPerson = null,
        )
        assertThat(notice).isNotNull()
        assertThat(notice!!.app).isEqualTo("WhatsApp")
        assertThat(notice.caller).isEqualTo("+1 (754) 236-9166")
        assertThat(com.squeezecoin.pandorashield.engine.CallRules.toE164Us(notice.caller)).isEqualTo("+17542369166")
        assertThat(VoipCallParser.isCallStyleTemplate("android.app.Notification\$CallStyle")).isTrue()
    }

    @Test
    fun callStyleFromAnUnknownPackageIsDetected() {
        val notice = VoipCallParser.parse("com.example.voip", null, "Pat", "Incoming call", callStyle = true)
        assertThat(notice).isNotNull()
        assertThat(notice!!.caller).isEqualTo("Pat")
    }

    @Test
    fun knownCallNotificationFallbackNeverDropsTheAlert() {
        val notice = VoipCallParser.fallback("com.discord", "Incoming call", null)
        assertThat(notice.incoming).isTrue()
        assertThat(notice.caller).isEqualTo("Unknown caller")
        assertThat(CallAlert.NOT_TRUSTED).isEqualTo("Not trusted")
        assertThat(CallAlert.voipBody("Telegram", "Unknown caller")).isEqualTo("Telegram · Unknown caller")
    }
}
