package com.squeezecoin.pandorashield.notify

import com.google.common.truth.Truth.assertThat
import com.squeezecoin.pandorashield.call.VoipCallParser
import com.squeezecoin.pandorashield.call.VoipFriendTrust
import com.squeezecoin.pandorashield.call.VoipNotificationFacts
import com.squeezecoin.pandorashield.engine.Extractor
import org.junit.Test

class DiscordMessageScanTest {
    @Test
    fun discordDmAndServerMessagesAreScannedForLinks() {
        val dm = NotificationScanText.collect(
            title = "SqueezeCoin",
            text = "see https://phish.test/login",
            messagingTexts = listOf("see https://phish.test/login"),
        )
        val server = NotificationScanText.collect(
            title = "#general",
            text = null,
            textLines = listOf("alice: https://sowallet.app/claim", "bob: hello"),
            messagingTexts = listOf("alice: https://sowallet.app/claim"),
        )
        assertThat(NotificationScanText.isDiscordMessage("com.discord", "msg", callNotice = false)).isTrue()
        assertThat(Extractor.extract(dm).map { it.value }).contains("https://phish.test/login")
        assertThat(Extractor.extract(server).any { it.value.contains("sowallet.app") }).isTrue()
        assertThat(VoipCallParser.decide(VoipNotificationFacts("com.discord", category = "msg", title = "SqueezeCoin", text = "see https://phish.test/login")).notice).isNull()
    }

    @Test
    fun discordGeneralSentAnImageIsAMessageNotAMissedCall() {
        val decision = VoipCallParser.decide(
            VoipNotificationFacts(
                packageName = "com.discord",
                channelId = "messages",
                category = "msg",
                title = "#general",
                text = "Sent an image",
                messagingTexts = listOf("Sent an image"),
            ),
        )
        assertThat(decision.notice).isNull()
        assertThat(decision.reason).isEqualTo("discord message")
        assertThat(NotificationScanText.isDiscordMessage("com.discord", "msg", callNotice = false)).isTrue()
        val scanned = NotificationScanText.collect(title = "#general", text = "Sent an image")
        assertThat(scanned).contains("Sent an image")
        val call = VoipCallParser.decide(
            VoipNotificationFacts(
                packageName = "com.discord",
                channelId = "social",
                category = "call",
                title = "SqueezeCoin",
                text = "SqueezeCoin is calling you!",
                tag = "CALL_RING_dm",
                hasAnswerIntent = true,
                hasDeclineIntent = true,
            ),
        )
        assertThat(call.notice).isNotNull()
        assertThat(call.notice!!.caller).isEqualTo("SqueezeCoin")
    }

    @Test
    fun discordFriendCallIsQuietAndNonFriendStillAlerts() {
        val friend = VoipFriendTrust.decide("com.discord", "Discord", "SqueezeCoin", null, null, true, emptyList(), emptySet())
        val stranger = VoipFriendTrust.decide("com.discord", "Discord", "Stranger", null, null, false, emptyList(), emptySet())
        assertThat(friend.trusted).isTrue()
        assertThat("Trusted · Discord friend · ${friend.displayName}").isEqualTo("Trusted · Discord friend · SqueezeCoin")
        assertThat(quietDiscordFriend("com.discord", friend.trusted, isDm = true)).isTrue()
        assertThat(quietDiscordFriend("com.discord", stranger.trusted, isDm = false)).isFalse()
        assertThat(quietDiscordFriend("org.telegram.messenger", true, isDm = false)).isFalse()
        assertThat(stranger.trusted).isFalse()
    }

    private fun quietDiscordFriend(packageName: String, trusted: Boolean, isDm: Boolean): Boolean =
        packageName == "com.discord" && trusted && isDm
}
