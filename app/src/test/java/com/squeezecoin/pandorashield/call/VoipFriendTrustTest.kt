package com.squeezecoin.pandorashield.call

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class VoipFriendTrustTest {
    private val carlos = ContactNameRecord(1, "Carlos Rivera", listOf("+17542369166"))

    @Test
    fun discordDmRingAndMissAreTrusted() {
        val ring = VoipFriendTrust.decide("com.discord", "Discord", "SqueezeCoin", null, null, true, emptyList(), emptySet())
        assertThat(ring.trusted).isTrue()
        assertThat(ring.reason).isEqualTo("Discord friend (DM call rang)")
        assertThat(CallAlert.TRUSTED).isEqualTo("Trusted")
        assertThat(CallAlert.friendBody("Discord", "SqueezeCoin", missed = false)).isEqualTo("Discord friend · SqueezeCoin")
        assertThat(CallAlert.friendBody("Discord", "SqueezeCoin", missed = true)).isEqualTo("Discord missed call · SqueezeCoin · Trusted")
    }

    @Test
    fun discordNonDmUnknownStaysNotTrusted() {
        val decision = VoipFriendTrust.decide("com.discord", "Discord", "Stranger", null, null, false, emptyList(), emptySet())
        assertThat(decision.trusted).isFalse()
        assertThat(CallAlert.NOT_TRUSTED).isEqualTo("Not trusted")
    }

    @Test
    fun trustedListMatchesPackageAndName() {
        val key = VoipFriendTrust.key("org.telegram.messenger", "Squeeze Coin")
        val decision = VoipFriendTrust.decide(
            "org.telegram.messenger",
            "Telegram",
            "Squeeze Coin",
            null,
            null,
            false,
            emptyList(),
            setOf(key),
        )
        assertThat(decision.trusted).isTrue()
        assertThat(decision.reason).isEqualTo("Trusted caller")
        assertThat(CallAlert.friendBody("Telegram", "Squeeze Coin", false)).isEqualTo("Telegram friend · Squeeze Coin")
    }

    @Test
    fun telegramPersonUriAndContactNameAreTrusted() {
        val byUri = VoipFriendTrust.decide(
            "org.telegram.messenger",
            "Telegram",
            "Carlos Rivera",
            null,
            "tel:+17542369166",
            false,
            listOf(carlos),
            emptySet(),
        )
        val byName = VoipFriendTrust.decide(
            "tw.nekomimi.nekogram",
            "Telegram",
            "Carlos Rivera",
            null,
            null,
            false,
            listOf(carlos),
            emptySet(),
        )
        assertThat(byUri.trusted).isTrue()
        assertThat(byName.trusted).isTrue()
        assertThat(byName.displayName).isEqualTo("Carlos Rivera")
    }

    @Test
    fun whatsappNameOnlyIsTrustedAndRawNumberIsNot() {
        val named = VoipFriendTrust.decide("com.whatsapp", "WhatsApp", "Squeeze Coin", null, null, false, emptyList(), emptySet())
        val raw = VoipFriendTrust.decide("com.whatsapp", "WhatsApp", "+1 415 555 0199", "+14155550199", null, false, emptyList(), emptySet())
        val contactNumber = VoipFriendTrust.decide("com.whatsapp", "WhatsApp", "+17542369166", "+17542369166", null, false, listOf(carlos), emptySet())
        assertThat(named.trusted).isTrue()
        assertThat(named.reason).isEqualTo("Saved WhatsApp contact name")
        assertThat(CallAlert.friendBody("WhatsApp", "Squeeze Coin", false)).isEqualTo("WhatsApp friend · Squeeze Coin")
        assertThat(raw.trusted).isFalse()
        assertThat(contactNumber.trusted).isTrue()
    }

    @Test
    fun signalUnknownCallerStaysNotTrusted() {
        val decision = VoipFriendTrust.decide("org.thoughtcrime.securesms", "Signal", "Unknown caller", null, null, false, emptyList(), emptySet())
        assertThat(decision.trusted).isFalse()
    }
}
