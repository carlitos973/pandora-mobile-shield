package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.io.File

class FeedParseTest {
    @Test
    fun metaMaskParseUsesBlacklistAndHonorsWhitelist() {
        val body = """
            {"blacklist":["evil.example","google.com"],"whitelist":["google.com"],"fuzzylist":["fakegoogle.com"]}
        """.trimIndent()
        val parsed = LiveSiteLookup.parseMetaMask(body)
        assertThat(parsed.blocked).contains("evil.example")
        assertThat(parsed.blocked).contains("google.com")
        assertThat(parsed.allowed).contains("google.com")
        assertThat(parsed.blocked).contains("fakegoogle.com")
        assertThat(LiveSiteLookup.listed("fakegoogle.com", "google.com")).isFalse()
        assertThat(LiveSiteLookup.listed("login.evil.example", "evil.example")).isTrue()
        assertThat(LiveSiteLookup.listed("evil.example", "evil.example")).isTrue()
    }

    @Test
    fun unavailableListsAreNotTreatedAsClean() = runBlocking<Unit> {
        val report = SiteVerdictEngine(UnavailableListLookup()).verify("https://fresh-site.example")
        assertThat(report.label).isEqualTo(SiteLabel.SUSPICIOUS)
        assertThat(report.gate()).isEqualTo(GateVerdict.HOLD)
        assertThat(report.checks.any { it.detail == "list unavailable" }).isTrue()
    }

    @Test
    fun freshFeedCacheIsReadWithoutARefreshWindowExpiry() = runBlocking<Unit> {
        val dir = File.createTempFile("pandora-feeds", "").apply { delete(); mkdirs() }
        val feeds = File(dir, "scam-feeds").apply { mkdirs() }
        File(feeds, "feed-0.txt").writeText("""{"blacklist":["cached-evil.example"],"whitelist":[]}""")
        File(feeds, "refreshed_at").writeText(System.currentTimeMillis().toString())
        val answer = LiveSiteLookup(dir).lists("cached-evil.example")
        assertThat(answer.checked).isTrue()
        assertThat(answer.hit).isEqualTo("cached-evil.example")
        dir.deleteRecursively()
    }

    @Test
    fun emptyFreshCacheIsNotRefetchedAndFailedFetchKeepsWhitelist() = runBlocking<Unit> {
        val dir = File.createTempFile("pandora-empty", "").apply { delete(); mkdirs() }
        val feeds = File(dir, "scam-feeds").apply { mkdirs() }
        File(feeds, "feed-0.txt").writeText("""{"blacklist":[],"whitelist":["safe.example"]}""")
        File(feeds, "refreshed_at").writeText(System.currentTimeMillis().toString())
        val lookup = LiveSiteLookup(dir)
        lookup.refreshFeeds()
        val answer = lookup.lists("safe.example")
        assertThat(answer.checked).isTrue()
        assertThat(answer.detail).isEqualTo("MetaMask whitelist")
        dir.deleteRecursively()
    }
}

private class UnavailableListLookup : SiteLookup {
    override suspend fun dns(host: String) = DnsAnswer(true, false, "resolved")
    override suspend fun redirects(url: String) = RedirectAnswer(listOf(url), url, false, url)
    override suspend fun rdap(host: String) = RdapAnswer(400, "Test", false, "old")
    override suspend fun tls(host: String) = TlsAnswer("CA", "2020", false, "cert", certAgeDays = 400)
    override suspend fun lists(host: String) = ListAnswer(null, false, "list unavailable")
    override suspend fun safeBrowsing(url: String, apiKey: String?) =
        SafeBrowsingAnswer(false, "Safe Browsing not configured", skipped = true)
}
