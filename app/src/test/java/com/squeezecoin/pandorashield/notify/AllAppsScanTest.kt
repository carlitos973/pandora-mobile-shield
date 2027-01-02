package com.squeezecoin.pandorashield.notify

import com.google.common.truth.Truth.assertThat
import com.squeezecoin.pandorashield.data.HomeStats
import com.squeezecoin.pandorashield.engine.Extractor
import org.junit.Test

class AllAppsScanTest {
    @Test
    fun youtubeFacebookAndGmailBareDomainsAreLinks() {
        val samples = listOf(
            Triple("com.google.android.youtube", "New video", "Watch squeezecoinhq.com/claim"),
            Triple("com.facebook.katana", "Marketplace", "Pay at drain-claim.xyz"),
            Triple("com.google.android.gm", "Invoice", "Open example.xyz/verify"),
        )
        samples.forEach { (pkg, title, text) ->
            val collected = NotificationScanText.collect(title, text, ticker = text)
            val links = Extractor.links(collected)
            assertThat(links).isNotEmpty()
            assertThat(HomeStats.labelForPackage(pkg)).isNotEmpty()
            assertThat(NotificationScanText.shouldScan(pkg, ownPackage = "com.squeezecoin.pandorashield.debug")).isTrue()
        }
        assertThat(NotificationScanText.shouldScan("com.squeezecoin.pandorashield.debug", "com.squeezecoin.pandorashield.debug")).isFalse()
    }

    @Test
    fun actionUrisAreIncludedInTheScanText() {
        val text = NotificationScanText.collect(
            title = "Offer",
            text = "Tap to open",
            actionUris = listOf("https://squeezecoinhq.com/claim"),
        )
        assertThat(Extractor.links(text).single().host).isEqualTo("squeezecoinhq.com")
    }

    @Test
    fun bareDomainOnlyInMessagingStyleIsExtracted() {
        val text = NotificationScanText.collect(
            title = "Squeeze Coin",
            text = null,
            messagingTexts = listOf("Squeezecoinhq.com"),
        )
        assertThat(Extractor.links(text).single().url).isEqualTo("https://squeezecoinhq.com")
    }
}
