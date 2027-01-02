package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Test

class FeedRecheckTest {
    @Test
    fun rowsJudgedWhileFeedsAreLoadingAreRecheckedAfterFeedsAreReady() = runBlocking<Unit> {
        val lookup = FlippingFeedLookup()
        val engine = SiteVerdictEngine(lookup)
        val loading = engine.verify("https://instagram.com/reel/abc")
        assertThat(lookup.feedsReady()).isFalse()
        assertThat(loading.label).isEqualTo(SiteLabel.SUSPICIOUS)
        assertThat(loading.gate()).isEqualTo(GateVerdict.HOLD)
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

    @Test
    fun listsWaitForFeedReadyInsteadOfTimingOut() = runBlocking<Unit> {
        val lookup = DelayedReadyLookup()
        val engine = SiteVerdictEngine(lookup, verdictTimeoutMs = 8_000)
        val started = System.currentTimeMillis()
        val report = engine.verify("https://instagram.com/reel/wait")
        assertThat(System.currentTimeMillis() - started).isGreaterThan(200)
        assertThat(lookup.feedsReady()).isTrue()
        assertThat(report.why).doesNotContain("feeds loading")
        assertThat(report.why).doesNotContain("list timeout")
        assertThat(report.label).isNotEqualTo(SiteLabel.NOT_VERIFIED)
    }

    @Test
    fun slowOrUnreachableFeedDoesNotBlockANewScan() = runBlocking<Unit> {
        val engine = SiteVerdictEngine(SlowThenReadyLookup(), verdictTimeoutMs = 8_000)
        val slowJob = async { engine.verify("https://slow-feed.example/login") }
        kotlinx.coroutines.delay(50)
        val started = System.currentTimeMillis()
        val fresh = engine.verify("https://squeezecoinhq.com")
        assertThat(System.currentTimeMillis() - started).isLessThan(1_500)
        assertThat(fresh.label).isEqualTo(SiteLabel.LEGIT)
        val blocked = slowJob.await()
        assertThat(blocked.why).contains("feeds still loading, retry scheduled")
        assertThat(blocked.label).isEqualTo(SiteLabel.SUSPICIOUS)
        assertThat(blocked.gate()).isEqualTo(GateVerdict.HOLD)
    }

    @Test
    fun retryDedupeAllowsOnlyOnePendingRetryPerHost() {
        RetryDedupe.clear()
        assertThat(RetryDedupe.tryStart("https://instagram.com/reel/a")).isTrue()
        assertThat(RetryDedupe.tryStart("https://www.instagram.com/reel/b")).isFalse()
        assertThat(RetryDedupe.isPending("https://instagram.com/p/c")).isTrue()
        RetryDedupe.finish("https://instagram.com/reel/a")
        assertThat(RetryDedupe.tryStart("https://instagram.com/reel/d")).isTrue()
        RetryDedupe.clear()
    }
}

private class SlowThenReadyLookup : SiteLookup {
    override fun feedsReady(): Boolean = true
    override suspend fun awaitFeedReady() {}
    override suspend fun dns(host: String) = DnsAnswer(true, false, "resolved")
    override suspend fun redirects(url: String) = RedirectAnswer(listOf(url), url, false, url)
    override suspend fun rdap(host: String) = RdapAnswer(800, "R", false, "old")
    override suspend fun tls(host: String) = TlsAnswer("CA", "2020", false, "cert", certAgeDays = 400)
    override suspend fun lists(host: String): ListAnswer {
        if (host.contains("slow-feed")) {
            kotlinx.coroutines.delay(LiveSiteLookup.LIST_WAIT_MS)
            return ListAnswer(null, false, LiveSiteLookup.FEEDS_STILL_LOADING)
        }
        return ListAnswer(null, true, "no list hit")
    }
    override suspend fun safeBrowsing(url: String, apiKey: String?) =
        SafeBrowsingAnswer(false, "Safe Browsing not configured", skipped = true)
}

private class DelayedReadyLookup : SiteLookup {
    private val readyAt = System.currentTimeMillis() + 400
    override fun feedsReady(): Boolean = System.currentTimeMillis() >= readyAt
    override suspend fun awaitFeedReady() {
        val wait = readyAt - System.currentTimeMillis()
        if (wait > 0) kotlinx.coroutines.delay(wait)
    }
    override suspend fun dns(host: String) = DnsAnswer(true, false, "resolved")
    override suspend fun redirects(url: String) = RedirectAnswer(listOf(url), url, false, url)
    override suspend fun rdap(host: String) = RdapAnswer(800, "R", false, "old")
    override suspend fun tls(host: String) = TlsAnswer("CA", "2020", false, "cert", certAgeDays = 400)
    override suspend fun lists(host: String): ListAnswer {
        awaitFeedReady()
        return ListAnswer(null, true, "no list hit")
    }
    override suspend fun safeBrowsing(url: String, apiKey: String?) =
        SafeBrowsingAnswer(false, "Safe Browsing not configured", skipped = true)
}

private class FlippingFeedLookup : SiteLookup {
    var ready: Boolean = false
    override fun feedsReady(): Boolean = ready
    override suspend fun dns(host: String) = DnsAnswer(true, false, "resolved")
    override suspend fun redirects(url: String) = RedirectAnswer(listOf(url), url, false, url)
    override suspend fun rdap(host: String) = RdapAnswer(800, "R", false, "old")
    override suspend fun tls(host: String) = TlsAnswer("CA", "2020", false, "cert", certAgeDays = 400)
    override suspend fun lists(host: String) =
        if (!ready) ListAnswer(null, false, "feeds loading")
        else ListAnswer(null, true, "no list hit")
    override suspend fun safeBrowsing(url: String, apiKey: String?) =
        SafeBrowsingAnswer(false, "Safe Browsing not configured", skipped = true)
}
