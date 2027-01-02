package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

class LookalikeFeedTest {
    @Test
    fun oginstagramReturnsSuspiciousBeforeAnyNetworkWhileFeedsHang() = runBlocking<Unit> {
        val lookup = HangingFeedLookup()
        val engine = SiteVerdictEngine(lookup)
        val started = System.currentTimeMillis()
        val report = withTimeout(500) { engine.verify("https://oginstagram.com/login") }
        assertThat(System.currentTimeMillis() - started).isLessThan(500)
        assertThat(report.label).isEqualTo(SiteLabel.SUSPICIOUS)
        assertThat(report.why).contains("Copycat of instagram.com")
        assertThat(lookup.networkCalls.get()).isEqualTo(0)
        assertThat(lookup.listCalls.get()).isEqualTo(0)
    }

    @Test
    fun oginstagramWithFeedsReadyAndRdapFailedIsSuspiciousCopycat() = runBlocking<Unit> {
        val report = SiteVerdictEngine(FeedsReadyRdapFailedLookup()).verify("https://oginstagram.com/reel/Dhp1CtDiSXF")
        assertThat(report.label).isEqualTo(SiteLabel.SUSPICIOUS)
        assertThat(report.headline()).isEqualTo("Suspicious")
        assertThat(report.why).contains("Copycat of instagram.com")
        assertThat(report.receiptText()).contains("Copycat of instagram.com")
        assertThat(report.checks.any { it.name == "lookalike" && it.detail == "Copycat of instagram.com" }).isTrue()
        assertThat(report.why).doesNotContain("Not verified yet")
        assertThat(report.label).isNotEqualTo(SiteLabel.NOT_VERIFIED)
    }

    @Test
    fun listedLookalikeEscalatesToScamBlocked() = runBlocking<Unit> {
        val report = SiteVerdictEngine(ListedLookalikeLookup()).verify("https://oginstagram.com")
        assertThat(report.label).isEqualTo(SiteLabel.SCAM_BLOCKED)
        assertThat(report.why).contains("Copycat of instagram.com")
    }

    @Test
    fun youngLookalikeEscalatesToScamBlocked() = runBlocking<Unit> {
        val report = SiteVerdictEngine(DelayedCountingLookup(delayMs = 1, ageDays = 12)).verify("https://oginstagram.com")
        assertThat(report.label).isEqualTo(SiteLabel.SCAM_BLOCKED)
        assertThat(report.why).contains("Copycat of instagram.com")
        assertThat(report.why).contains("registered 12 days ago")
    }

    @Test
    fun failedOrEmptyFetchKeepsCachedListsAndWhitelist() = runBlocking<Unit> {
        val dir = File.createTempFile("pandora-keep", "").apply { delete(); mkdirs() }
        val feeds = File(dir, "scam-feeds").apply { mkdirs() }
        File(feeds, "feed-0.txt").writeText("""{"blacklist":["evil.example"],"whitelist":["safe.example"]}""")
        File(feeds, "refreshed_at").writeText(System.currentTimeMillis().toString())
        val lookup = LiveSiteLookup(dir)
        assertThat(lookup.lists("evil.example").hit).isEqualTo("evil.example")
        assertThat(lookup.lists("safe.example").detail).isEqualTo("MetaMask whitelist")

        lookup.markFeedsStaleForTest()
        lookup.feedFetcher = { null }
        lookup.refreshFeeds()
        assertThat(lookup.lists("evil.example").hit).isEqualTo("evil.example")
        assertThat(lookup.lists("safe.example").detail).isEqualTo("MetaMask whitelist")
        assertThat(lookup.cachedWhitelistHosts()).contains("safe.example")

        lookup.markFeedsStaleForTest()
        lookup.feedFetcher = { """{"blacklist":[],"whitelist":[]}""" }
        lookup.refreshFeeds()
        assertThat(lookup.lists("evil.example").hit).isEqualTo("evil.example")
        assertThat(lookup.cachedWhitelistHosts()).contains("safe.example")
        dir.deleteRecursively()
    }

    @Test
    fun allowlistedLegitReceiptSaysPandoraSafeList() = runBlocking<Unit> {
        val report = SiteVerdictEngine(DelayedCountingLookup(1)).verify("https://squeezecoinhq.com")
        assertThat(report.label).isEqualTo(SiteLabel.LEGIT)
        assertThat(report.why).contains("Allowlisted (Pandora safe list)")
    }

    @Test
    fun telegramLoginKeepsShortenerNote() = runBlocking<Unit> {
        val report = SiteVerdictEngine(DelayedCountingLookup(1)).verify("https://t.me/login/123456")
        assertThat(report.why).contains("shortened/redirect link")
        assertThat(report.why).contains("Official Telegram login URL")
        assertThat(report.checks.any { it.detail == "shortened/redirect link" }).isTrue()
    }
}

private class HangingFeedLookup : SiteLookup {
    val networkCalls = AtomicInteger()
    val listCalls = AtomicInteger()
    override fun feedsReady(): Boolean = false
    override suspend fun dns(host: String): DnsAnswer {
        networkCalls.incrementAndGet()
        delay(Long.MAX_VALUE)
        return DnsAnswer(true, false, "late")
    }
    override suspend fun redirects(url: String): RedirectAnswer {
        networkCalls.incrementAndGet()
        delay(Long.MAX_VALUE)
        return RedirectAnswer(listOf(url), url, false, url)
    }
    override suspend fun rdap(host: String): RdapAnswer {
        networkCalls.incrementAndGet()
        delay(Long.MAX_VALUE)
        return RdapAnswer(10, "R", false, "young")
    }
    override suspend fun tls(host: String): TlsAnswer {
        networkCalls.incrementAndGet()
        delay(Long.MAX_VALUE)
        return TlsAnswer("CA", "2020", false, "cert", certAgeDays = 400)
    }
    override suspend fun lists(host: String): ListAnswer {
        listCalls.incrementAndGet()
        delay(Long.MAX_VALUE)
        return ListAnswer(null, false, "feeds loading")
    }
    override suspend fun safeBrowsing(url: String, apiKey: String?): SafeBrowsingAnswer {
        networkCalls.incrementAndGet()
        delay(Long.MAX_VALUE)
        return SafeBrowsingAnswer(false, "late")
    }
    override suspend fun refreshFeeds() {
        delay(Long.MAX_VALUE)
    }
}

private class FeedsReadyRdapFailedLookup : SiteLookup {
    override fun feedsReady(): Boolean = true
    override suspend fun dns(host: String) = DnsAnswer(true, false, "resolved")
    override suspend fun redirects(url: String) = RedirectAnswer(listOf(url), url, false, url)
    override suspend fun rdap(host: String) = RdapAnswer(null, null, true, "RDAP failed")
    override suspend fun tls(host: String) = TlsAnswer("CN=WE1,O=Google Trust Services", "2026", false, "issuer CN=WE1,O=Google Trust Services", certAgeDays = 400)
    override suspend fun lists(host: String) = ListAnswer(null, true, "no list hit")
    override suspend fun safeBrowsing(url: String, apiKey: String?) =
        SafeBrowsingAnswer(false, "Safe Browsing not configured", skipped = true)
}

private class ListedLookalikeLookup : SiteLookup {
    override suspend fun dns(host: String) = DnsAnswer(true, false, "resolved")
    override suspend fun redirects(url: String) = RedirectAnswer(listOf(url), url, false, url)
    override suspend fun rdap(host: String) = RdapAnswer(800, "R", false, "old")
    override suspend fun tls(host: String) = TlsAnswer("CA", "2020", false, "cert", certAgeDays = 400)
    override suspend fun lists(host: String) = ListAnswer("oginstagram.com", true, "listed on oginstagram.com")
    override suspend fun safeBrowsing(url: String, apiKey: String?) =
        SafeBrowsingAnswer(false, "Safe Browsing not configured", skipped = true)
}
