package com.squeezecoin.pandorashield.call

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class VoipNameMatchTest {
    private val carlos = ContactNameRecord(1, "Carlos Rivera", listOf("+1 415 555 0100"))

    @Test
    fun exactNormalizedNameMatches() {
        val decision = VoipNameMatch.decide("  carlos   rivera  ", "Incoming voice call", listOf(carlos))
        assertThat(decision.inContacts).isTrue()
        assertThat(CallAlert.IN_CONTACTS).isEqualTo("In contacts")
        assertThat(CallAlert.voipBody("WhatsApp", "Carlos Rivera")).isEqualTo("WhatsApp · Carlos Rivera")
    }

    @Test
    fun emojiAndCaseDoNotBlockAMatch() {
        val decision = VoipNameMatch.decide("Carlos Rivera 😀", null, listOf(carlos))
        assertThat(decision.inContacts).isTrue()
    }

    @Test
    fun genericTitlesAreNotTrusted() {
        listOf("Unknown", "Incoming call", "Incoming voice call", "Incoming video call", "😀😀", "", "   ").forEach { title ->
            assertThat(VoipNameMatch.decide(title, null, listOf(carlos)).inContacts).isFalse()
        }
    }

    @Test
    fun sharedDisplayNameIsNotTrusted() {
        val other = ContactNameRecord(2, "Carlos Rivera", listOf("+1 415 555 0199"))
        val decision = VoipNameMatch.decide("Carlos Rivera", null, listOf(carlos, other))
        assertThat(decision.inContacts).isFalse()
    }

    @Test
    fun mismatchedNotificationNumberIsNotTrusted() {
        val decision = VoipNameMatch.decide("Carlos Rivera", "Incoming call +1 202 555 0199", listOf(carlos))
        assertThat(decision.inContacts).isFalse()
    }

    @Test
    fun matchingNotificationNumberStaysInContacts() {
        val decision = VoipNameMatch.decide("Carlos Rivera", "Incoming call +1 415 555 0100", listOf(carlos))
        assertThat(decision.inContacts).isTrue()
    }
}
