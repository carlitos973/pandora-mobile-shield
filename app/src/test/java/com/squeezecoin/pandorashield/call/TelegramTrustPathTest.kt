package com.squeezecoin.pandorashield.call

import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Test

class TelegramTrustPathTest {
    private val callStyle = VoipNotificationFacts(
        packageName = "org.telegram.messenger",
        channelId = "incoming_calls",
        category = "call",
        template = "android.app.Notification\$CallStyle",
        flags = 128,
        title = "Squeeze Coin",
        text = "Incoming call",
        callPerson = "Squeeze Coin",
        hasFullScreenIntent = true,
        callStyle = true,
        personUri = "tel:+17542369166",
    )

    @Before
    fun reset() {
        KnownDmPartners.clear()
    }

    @Test
    fun callStyleShapeKeepsSqueezeCoinAndCallPerson() {
        val decision = VoipCallParser.decide(callStyle)
        assertThat(decision.notice).isNotNull()
        assertThat(decision.notice!!.caller).isEqualTo("Squeeze Coin")
        assertThat(decision.notice!!.personUri).isEqualTo("tel:+17542369166")
        assertThat(decision.reason).isEqualTo("ringing")
        assertThat(callStyle.callPerson).isEqualTo("Squeeze Coin")
    }

    @Test
    fun phoneLookupTelUriTrustsCarlosRivera() {
        val friend = decide(phoneLookupName = "Carlos Rivera")
        assertThat(friend.trusted).isTrue()
        assertThat(friend.displayName).isEqualTo("Carlos Rivera")
        assertThat(friend.reason).isEqualTo(VoipFriendTrust.PHONE_LOOKUP)
        assertQuiet(friend)
    }

    @Test
    fun mailtoLookupAlsoTrusts() {
        val friend = VoipFriendTrust.decide(
            packageName = "org.telegram.messenger",
            app = "Telegram",
            caller = "Squeeze Coin",
            number = null,
            personUri = "mailto:carlos@example.com",
            isDm = false,
            contacts = emptyList(),
            trustedCallers = emptySet(),
            phoneLookupName = "Carlos Rivera",
        )
        assertThat(friend.trusted).isTrue()
        assertThat(friend.reason).isEqualTo(VoipFriendTrust.PHONE_LOOKUP)
    }

    @Test
    fun syncedTelegramRawContactTrustsAggregateName() {
        val friend = decide(syncedContactName = "Carlos Rivera")
        assertThat(friend.trusted).isFalse()
        assertThat(friend.displayName).isEqualTo("Carlos Rivera")
        assertThat(friend.reason).isEqualTo("Matched synced app contact name only")
        assertThat(SyncedAppContacts.accountTypes("org.telegram.messenger")).contains("org.telegram.messenger")
        assertThat(SyncedAppContacts.accountTypes("com.whatsapp")).contains("com.whatsapp")
        assertThat(friend.trusted).isFalse()
    }

    @Test
    fun knownMessagingStylePartnerTrustsLaterCall() {
        KnownDmPartners.remember(null, "org.telegram.messenger", "Squeeze Coin", "ndid_7103094459")
        val known = KnownDmPartners.known(null, "org.telegram.messenger", "Squeeze Coin")
        assertThat(known).isTrue()
        val friend = decide(knownDmPartner = known)
        assertThat(friend.trusted).isFalse()
        assertThat(friend.reason).isEqualTo(VoipFriendTrust.KNOWN_DM)
    }

    @Test
    fun trustThisCallerTrustsLaterTelegramRing() {
        val key = VoipFriendTrust.key("org.telegram.messenger", "Squeeze Coin")
        val friend = VoipFriendTrust.decide(
            "org.telegram.messenger",
            "Telegram",
            "Squeeze Coin",
            null,
            null,
            false,
            emptyList(),
            setOf(key),
        )
        assertThat(friend.trusted).isTrue()
        assertThat(friend.reason).isEqualTo(VoipFriendTrust.TRUSTED_LIST)
        assertQuiet(friend)
    }

    @Test
    fun unmatchedTelegramDisplayNameStaysNotTrusted() {
        val friend = VoipFriendTrust.decide(
            "org.telegram.messenger",
            "Telegram",
            "Squeeze Coin",
            null,
            null,
            false,
            emptyList(),
            emptySet(),
        )
        assertThat(friend.trusted).isFalse()
        assertThat(friend.reason).isEqualTo(ContactResolver.NONE)
        assertThat(friend.displayName).isEqualTo("Squeeze Coin")
    }

    @Test
    fun whatsappUsesTheSameTrustPaths() {
        val synced = VoipFriendTrust.decide(
            "com.whatsapp",
            "WhatsApp",
            "Squeeze Coin",
            null,
            null,
            false,
            emptyList(),
            emptySet(),
            syncedContactName = "Carlos Rivera",
        )
        val unknown = VoipFriendTrust.decide(
            "com.whatsapp",
            "WhatsApp",
            "Stranger",
            null,
            null,
            false,
            emptyList(),
            emptySet(),
        )
        assertThat(synced.trusted).isFalse()
        assertThat(synced.reason).isEqualTo("Matched synced app contact name only")
        assertThat(unknown.trusted).isFalse()
    }

    private fun decide(
        phoneLookupName: String? = null,
        syncedContactName: String? = null,
        knownDmPartner: Boolean = false,
    ) = VoipFriendTrust.decide(
        packageName = "org.telegram.messenger",
        app = "Telegram",
        caller = "Squeeze Coin",
        number = null,
        personUri = if (phoneLookupName != null) callStyle.personUri else null,
        isDm = false,
        contacts = emptyList(),
        trustedCallers = emptySet(),
        phoneLookupName = phoneLookupName,
        syncedContactName = syncedContactName,
        knownDmPartner = knownDmPartner,
    )

    private fun assertQuiet(friend: FriendDecision) {
        assertThat(friend.trusted).isTrue()
        assertThat(CallAlert.title(true)).isEqualTo("Trusted")
    }
}
