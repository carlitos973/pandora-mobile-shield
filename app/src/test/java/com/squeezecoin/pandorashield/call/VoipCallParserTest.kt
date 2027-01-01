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
    }

    @Test
    fun callStyleFallbackUsesCategoryAndPackageBelowApi31() {
        val byCategory = VoipCallParser.parse("com.example.voip", "call", "Incoming call", "Pat", callStyle = false)
        val byPackage = VoipCallParser.parse("com.whatsapp", null, "Mom", "Incoming voice call", callStyle = false)
        assertThat(byCategory).isNotNull()
        assertThat(byPackage).isNotNull()
    }

    @Test
    fun callStyleFromAnUnknownPackageIsDetected() {
        val notice = VoipCallParser.parse("com.example.voip", null, "Pat", "Incoming call", callStyle = true)
        assertThat(notice).isNotNull()
        assertThat(notice!!.caller).isEqualTo("Pat")
    }
}
