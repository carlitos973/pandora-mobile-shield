package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Test

class SiteVerdictTest {
    @Test
    fun listHitIsScamBlocked() = runBlocking {
        val report = engine(FakeLookup(listHit = "MetaMask")).verify("https://evil.example/claim")
        assertThat(report.label).isEqualTo(SiteLabel.SCAM_BLOCKED)
        assertThat(report.receiptText()).contains("MetaMask")
    }

    @Test
    fun youngDomainIsSuspicious() = runBlocking {
        val report = engine(FakeLookup(ageDays = 10)).verify("https://fresh.example")
        assertThat(report.label).isEqualTo(SiteLabel.SUSPICIOUS)
    }

    @Test
    fun lookalikeIsSuspiciousAndYoungLookalikeIsBlocked() = runBlocking {
        val alone = engine(FakeLookup(ageDays = 800)).verify("https://phanton.app")
        assertThat(alone.label).isEqualTo(SiteLabel.SUSPICIOUS)
        val young = engine(FakeLookup(ageDays = 12)).verify("https://phanton.app")
        assertThat(young.label).isEqualTo(SiteLabel.SCAM_BLOCKED)
    }

    @Test
    fun shortenerExpansionVerdictsTheFinalDomain() = runBlocking {
        val lookup = FakeLookup(
            ageDays = 900,
            chain = listOf("https://bit.ly/x", "https://squeezecoinhq.com/"),
            finalUrl = "https://squeezecoinhq.com/",
        )
        val report = engine(lookup).verify("https://bit.ly/x")
        assertThat(report.finalUrl).isEqualTo("https://squeezecoinhq.com/")
        assertThat(report.chain).containsExactly("https://bit.ly/x", "https://squeezecoinhq.com/").inOrder()
        assertThat(report.label).isEqualTo(SiteLabel.LEGIT)
    }

    @Test
    fun offlineIsNotVerified() = runBlocking {
        val report = engine(FakeLookup(offline = true)).verify("https://example.com")
        assertThat(report.label).isEqualTo(SiteLabel.SUSPICIOUS)
        assertThat(report.gate()).isEqualTo(GateVerdict.HOLD)
        assertThat(report.why).contains("HOLD")
    }

    @Test
    fun allowlistedSqueezeIsLegit() = runBlocking {
        val report = engine(FakeLookup(ageDays = 400)).verify("https://squeezecoinhq.com")
        assertThat(report.label).isEqualTo(SiteLabel.LEGIT)
        assertThat(report.headline()).isEqualTo("Legit")
        assertThat(report.why).contains("Allowlisted (Pandora safe list)")
    }

    @Test
    fun timeoutIsNotVerified() = runBlocking {
        val report = SiteVerdictEngine(
            SlowLookup(),
            dnsTimeoutMs = 40,
            redirectTimeoutMs = 40,
            rdapTimeoutMs = 40,
            tlsTimeoutMs = 40,
        ).verify("https://slow.example")
        assertThat(report.label).isEqualTo(SiteLabel.SUSPICIOUS)
        assertThat(report.gate()).isEqualTo(GateVerdict.HOLD)
        assertThat(report.why).contains("HOLD")
    }

    @Test
    fun cacheHitDoesNotTouchTheNetwork() = runBlocking {
        val lookup = CountingLookup()
        val engine = SiteVerdictEngine(lookup)
        val first = engine.verify("https://squeezecoinhq.com")
        val calls = lookup.calls
        val second = engine.verify("https://squeezecoinhq.com")
        assertThat(first.label).isEqualTo(SiteLabel.LEGIT)
        assertThat(second.label).isEqualTo(SiteLabel.LEGIT)
        assertThat(lookup.calls).isEqualTo(calls)
        assertThat(engine.cached("squeezecoinhq.com")).isNotNull()
    }

    private fun engine(lookup: SiteLookup) = SiteVerdictEngine(lookup)
}

private class SlowLookup : SiteLookup {
    override suspend fun dns(host: String): DnsAnswer {
        kotlinx.coroutines.delay(500)
        return DnsAnswer(true, false, "late")
    }
    override suspend fun redirects(url: String): RedirectAnswer {
        kotlinx.coroutines.delay(500)
        return RedirectAnswer(listOf(url), url, false, url)
    }
    override suspend fun rdap(host: String): RdapAnswer {
        kotlinx.coroutines.delay(500)
        return RdapAnswer(400, "Test", false, "old")
    }
    override suspend fun tls(host: String): TlsAnswer {
        kotlinx.coroutines.delay(500)
        return TlsAnswer("CA", "2020", false, "cert", certAgeDays = 400)
    }
    override suspend fun lists(host: String) = ListAnswer(null, true, "no list hit")
    override suspend fun safeBrowsing(url: String, apiKey: String?) = SafeBrowsingAnswer(false, "Safe Browsing not configured", true)
}

private class CountingLookup : SiteLookup {
    var calls = 0
    override suspend fun dns(host: String): DnsAnswer {
        calls += 1
        return DnsAnswer(true, false, "resolved")
    }
    override suspend fun redirects(url: String): RedirectAnswer {
        calls += 1
        return RedirectAnswer(listOf(url), url, false, url)
    }
    override suspend fun rdap(host: String): RdapAnswer {
        calls += 1
        return RdapAnswer(400, "Test", false, "old")
    }
    override suspend fun tls(host: String): TlsAnswer {
        calls += 1
        return TlsAnswer("CA", "2020", false, "cert", certAgeDays = 400)
    }
    override suspend fun lists(host: String): ListAnswer {
        calls += 1
        return ListAnswer(null, true, "no list hit")
    }
    override suspend fun safeBrowsing(url: String, apiKey: String?): SafeBrowsingAnswer {
        calls += 1
        return SafeBrowsingAnswer(false, "Safe Browsing not configured", true)
    }
}

private class FakeLookup(
    private val ageDays: Int? = 400,
    private val listHit: String? = null,
    private val offline: Boolean = false,
    private val chain: List<String> = emptyList(),
    private val finalUrl: String? = null,
) : SiteLookup {
    override suspend fun dns(host: String) =
        if (offline) DnsAnswer(false, false, "offline", failed = true) else DnsAnswer(true, false, "resolved")

    override suspend fun redirects(url: String): RedirectAnswer {
        if (offline) return RedirectAnswer(emptyList(), url, true, "offline")
        val hops = chain.ifEmpty { listOf(url) }
        return RedirectAnswer(hops, finalUrl ?: hops.last(), false, hops.joinToString(" -> "))
    }

    override suspend fun rdap(host: String) =
        if (offline) RdapAnswer(null, null, true, "offline") else RdapAnswer(ageDays, "Test Registrar", false, "registered $ageDays days ago")

    override suspend fun tls(host: String) =
        if (offline) TlsAnswer(null, null, true, "offline") else TlsAnswer("Test CA", "2020-01-01", false, "issuer Test CA", certAgeDays = 400)

    override suspend fun lists(host: String) =
        if (offline) ListAnswer(null, false, "offline") else ListAnswer(listHit, true, listHit ?: "no list hit")

    override suspend fun safeBrowsing(url: String, apiKey: String?) =
        SafeBrowsingAnswer(false, "Safe Browsing not configured", skipped = true)
}
