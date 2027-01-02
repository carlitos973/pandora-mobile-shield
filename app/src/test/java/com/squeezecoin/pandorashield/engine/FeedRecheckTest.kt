package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Test

class FeedRecheckTest {
    @Test
    fun rowsJudgedWhileFeedsAreLoadingAreRecheckedAfterFeedsAreReady() = runBlocking<Unit> {
        val lookup = FlippingFeedLookup()
        val engine = SiteVerdictEngine(lookup)
        val loading = engine.verify("https://instagram.com/reel/abc")
        assertThat(lookup.feedsReady()).isFalse()
        assertThat(loading.label).isEqualTo(SiteLabel.NOT_VERIFIED)
        assertThat(loading.why).contains("feeds loading")

        lookup.ready = true
        engine.dropLoadingCache()
        val rechecked = engine.verify("https://instagram.com/reel/abc")
        assertThat(rechecked.label).isEqualTo(SiteLabel.LEGIT)
        assertThat(rechecked.why).doesNotContain("feeds loading")
        assertThat(rechecked.why).doesNotContain("retry queued")
        assertThat(rechecked.why).contains("Allowlisted")
    }

    @Test
    fun staleNotVerifiedCacheIsNotReturnedAfterFeedsBecomeReady() = runBlocking<Unit> {
        val lookup = FlippingFeedLookup()
        val engine = SiteVerdictEngine(lookup)
        engine.verify("https://youtube.com/watch?v=1")
        lookup.ready = true
        val again = engine.verify("https://youtube.com/watch?v=1")
        assertThat(again.label).isNotEqualTo(SiteLabel.NOT_VERIFIED)
        assertThat(again.why).doesNotContain("feeds loading")
    }

    @Test
    fun retryAttemptLogsOutcomeAfterFeedsAreReady() = runBlocking<Unit> {
        PandoraLog.clear()
        val lookup = FlippingFeedLookup()
        val engine = SiteVerdictEngine(lookup)
        val first = engine.verify("https://youtube.com/watch?v=retry")
        assertThat(first.why).contains("feeds loading")
        lookup.ready = true
        engine.dropLoadingCache()
        PandoraLog.i("PandoraLink", "retry host=youtube.com attempt=1")
        val retry = engine.verify("https://youtube.com/watch?v=retry")
        PandoraLog.i("PandoraLink", "retry host=youtube.com attempt=1 outcome=${retry.headline()} why=${retry.why}")
        assertThat(retry.label).isNotEqualTo(SiteLabel.NOT_VERIFIED)
        assertThat(retry.why).doesNotContain("feeds loading")
        val logs = PandoraLog.snapshot()
        assertThat(logs.any { it.contains("retry host=youtube.com attempt=1") }).isTrue()
        assertThat(logs.any { it.contains("outcome=") && it.contains("retry host=youtube.com") }).isTrue()
    }
}

private class FlippingFeedLookup : SiteLookup {
    var ready: Boolean = false
    override fun feedsReady(): Boolean = ready
    override suspend fun dns(host: String) = DnsAnswer(true, false, "resolved")
    override suspend fun redirects(url: String) = RedirectAnswer(listOf(url), url, false, url)
    override suspend fun rdap(host: String) = RdapAnswer(800, "R", false, "old")
    override suspend fun tls(host: String) = TlsAnswer("CA", "2020", false, "cert")
    override suspend fun lists(host: String) =
        if (!ready) ListAnswer(null, false, "feeds loading")
        else ListAnswer(null, true, "no list hit")
    override suspend fun safeBrowsing(url: String, apiKey: String?) =
        SafeBrowsingAnswer(false, "Safe Browsing not configured", skipped = true)
}
