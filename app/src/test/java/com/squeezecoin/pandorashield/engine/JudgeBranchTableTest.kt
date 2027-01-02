package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Test

class JudgeBranchTableTest {
    @Test
    fun everyJudgeBranchReturnsTheExpectedLabel() = runBlocking<Unit> {
        val rows = listOf(
            BranchCase("list hit", "https://listed.example", BranchLookup(listHit = "listed.example"), SiteLabel.SCAM_BLOCKED),
            BranchCase("lookalike and young", "https://phanton.app", BranchLookup(ageDays = 12), SiteLabel.SCAM_BLOCKED),
            BranchCase("lookalike only", "https://phanton.app", BranchLookup(ageDays = 800), SiteLabel.SUSPICIOUS),
            BranchCase("young domain", "https://fresh.example", BranchLookup(ageDays = 10), SiteLabel.SUSPICIOUS),
            BranchCase("bad redirect", "https://hop.example", BranchLookup(chainSize = 6), SiteLabel.SUSPICIOUS),
            BranchCase("nxdomain", "https://missing.example", BranchLookup(nxdomain = true), SiteLabel.SUSPICIOUS),
            BranchCase("lists not checked", "https://unchecked.example", BranchLookup(listsChecked = false), SiteLabel.SUSPICIOUS),
            BranchCase("telegram login", "https://t.me/login/abc", BranchLookup(ageDays = 400), SiteLabel.SUSPICIOUS),
            BranchCase("allowlisted", "https://squeezecoinhq.com", BranchLookup(ageDays = 400), SiteLabel.LEGIT),
            BranchCase("aged clean domain", "https://aged.example", BranchLookup(ageDays = 800), SiteLabel.NO_RED_FLAGS),
            BranchCase("partial checks", "https://partial.example", BranchLookup(ageDays = 100), SiteLabel.NO_RED_FLAGS),
            BranchCase("all network failed", "https://offline.example", BranchLookup(offline = true, listsChecked = true), SiteLabel.SUSPICIOUS),
            BranchCase("list hit beats young lookalike", "https://phanton.app", BranchLookup(ageDays = 12, listHit = "phanton.app"), SiteLabel.SCAM_BLOCKED),
            BranchCase("list hit beats allowlist", "https://squeezecoinhq.com", BranchLookup(listHit = "squeezecoinhq.com"), SiteLabel.LEGIT),
            BranchCase("young beats allowlist legit", "https://youtube.com", BranchLookup(ageDays = 10), SiteLabel.SUSPICIOUS),
            BranchCase("unchecked lists beat allowlist legit", "https://squeezecoinhq.com", BranchLookup(listsChecked = false), SiteLabel.SUSPICIOUS),
            BranchCase("nxdomain beats aged legit", "https://aged.example", BranchLookup(ageDays = 800, nxdomain = true), SiteLabel.SUSPICIOUS),
        )
        rows.forEach { row ->
            val report = SiteVerdictEngine(row.lookup).verify(row.url)
            assertThat(report.label).isEqualTo(row.expected)
        }
        assertThat(rows.map { it.name }).containsExactly(
            "list hit",
            "lookalike and young",
            "lookalike only",
            "young domain",
            "bad redirect",
            "nxdomain",
            "lists not checked",
            "telegram login",
            "allowlisted",
            "aged clean domain",
            "partial checks",
            "all network failed",
            "list hit beats young lookalike",
            "list hit beats allowlist",
            "young beats allowlist legit",
            "unchecked lists beat allowlist legit",
            "nxdomain beats aged legit",
        ).inOrder()
    }

    @Test
    fun verdictTimeoutCancelsChildLookupJobs() = runBlocking<Unit> {
        val lookup = CancelTrackingLookup()
        val engine = SiteVerdictEngine(
            lookup,
            dnsTimeoutMs = 5_000,
            redirectTimeoutMs = 5_000,
            rdapTimeoutMs = 5_000,
            tlsTimeoutMs = 5_000,
            verdictTimeoutMs = 60,
        )
        val report = engine.verify("https://hang-children.example")
        delay(80)
        assertThat(report.label).isEqualTo(SiteLabel.SUSPICIOUS)
        assertThat(lookup.active.get()).isEqualTo(0)
        assertThat(lookup.cancelled.get()).isGreaterThan(0)
        assertThat(lookup.completed.get()).isEqualTo(0)
    }

    @Test
    fun verdictTimeoutReturnsPartialChecksAndDoesNotCancelLookalike() = runBlocking<Unit> {
        val engine = SiteVerdictEngine(
            SlowBranchLookup(),
            dnsTimeoutMs = 2_000,
            redirectTimeoutMs = 2_000,
            rdapTimeoutMs = 2_000,
            tlsTimeoutMs = 2_000,
            verdictTimeoutMs = 80,
        )
        val started = System.currentTimeMillis()
        val report = engine.verify("https://slow-verdict.example")
        assertThat(System.currentTimeMillis() - started).isLessThan(1_500)
        assertThat(report.checks).isNotEmpty()
        assertThat(report.label).isEqualTo(SiteLabel.SUSPICIOUS)

        val lookalike = SiteVerdictEngine(
            HangingLookalikeLookup(),
            verdictTimeoutMs = 1,
        ).verify("https://oginstagram.com/login")
        assertThat(lookalike.label).isEqualTo(SiteLabel.SUSPICIOUS)
        assertThat(lookalike.why).contains("Copycat of instagram.com")
    }

    @Test
    fun unverifiedReportUsesNormalizedHost() {
        val report = SiteVerdictEngine.unverifiedReport("https://WWW.YouTube.com./watch?v=1")
        assertThat(report.host).isEqualTo("youtube.com")
        assertThat(report.url).isEqualTo("https://WWW.YouTube.com./watch?v=1")
    }

    private data class BranchCase(
        val name: String,
        val url: String,
        val lookup: SiteLookup,
        val expected: SiteLabel,
    )
}

private class BranchLookup(
    private val ageDays: Int? = 400,
    private val listHit: String? = null,
    private val listsChecked: Boolean = true,
    private val nxdomain: Boolean = false,
    private val chainSize: Int = 1,
    private val offline: Boolean = false,
) : SiteLookup {
    override suspend fun dns(host: String) = when {
        offline -> DnsAnswer(false, false, "offline", failed = true)
        nxdomain -> DnsAnswer(false, true, "NXDOMAIN")
        else -> DnsAnswer(true, false, "resolved")
    }

    override suspend fun redirects(url: String): RedirectAnswer {
        if (offline) return RedirectAnswer(emptyList(), url, true, "offline")
        val chain = (1..chainSize).map { "$url/$it" }
        return RedirectAnswer(chain, chain.last(), chainSize > 5, chain.joinToString(" -> "))
    }

    override suspend fun rdap(host: String) =
        if (offline) RdapAnswer(null, null, true, "offline")
        else RdapAnswer(ageDays, "Registrar", ageDays == null, "registered $ageDays days ago")

    override suspend fun tls(host: String) =
        if (offline) TlsAnswer(null, null, true, "offline")
        else TlsAnswer("Test CA", "2020", false, "cert", certAgeDays = 400, firstSeenDays = 400)

    override suspend fun lists(host: String) =
        ListAnswer(listHit, listsChecked, if (!listsChecked) "list unavailable" else listHit ?: "no list hit")

    override suspend fun safeBrowsing(url: String, apiKey: String?) =
        SafeBrowsingAnswer(false, "Safe Browsing not configured", skipped = true)
}

private class CancelTrackingLookup : SiteLookup {
    val active = java.util.concurrent.atomic.AtomicInteger(0)
    val cancelled = java.util.concurrent.atomic.AtomicInteger(0)
    val completed = java.util.concurrent.atomic.AtomicInteger(0)

    private suspend fun hang() {
        active.incrementAndGet()
        try {
            delay(10_000)
            completed.incrementAndGet()
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            cancelled.incrementAndGet()
            throw cancel
        } finally {
            active.decrementAndGet()
        }
    }

    override suspend fun dns(host: String): DnsAnswer {
        hang()
        return DnsAnswer(true, false, "late")
    }
    override suspend fun redirects(url: String): RedirectAnswer {
        hang()
        return RedirectAnswer(listOf(url), url, false, url)
    }
    override suspend fun rdap(host: String): RdapAnswer {
        hang()
        return RdapAnswer(400, "R", false, "old")
    }
    override suspend fun tls(host: String): TlsAnswer {
        hang()
        return TlsAnswer("CA", "2020", false, "cert", certAgeDays = 400, firstSeenDays = 400)
    }
    override suspend fun lists(host: String): ListAnswer {
        hang()
        return ListAnswer(null, true, "no list hit")
    }
    override suspend fun safeBrowsing(url: String, apiKey: String?): SafeBrowsingAnswer {
        hang()
        return SafeBrowsingAnswer(false, "late")
    }
}

private class SlowBranchLookup : SiteLookup {
    override suspend fun dns(host: String): DnsAnswer {
        delay(400)
        return DnsAnswer(true, false, "late")
    }
    override suspend fun redirects(url: String): RedirectAnswer {
        delay(400)
        return RedirectAnswer(listOf(url), url, false, url)
    }
    override suspend fun rdap(host: String): RdapAnswer {
        delay(400)
        return RdapAnswer(400, "R", false, "old")
    }
    override suspend fun tls(host: String): TlsAnswer {
        delay(400)
        return TlsAnswer("CA", "2020", false, "cert", certAgeDays = 400, firstSeenDays = 400)
    }
    override suspend fun lists(host: String): ListAnswer {
        delay(400)
        return ListAnswer(null, true, "no list hit")
    }
    override suspend fun safeBrowsing(url: String, apiKey: String?): SafeBrowsingAnswer {
        delay(400)
        return SafeBrowsingAnswer(false, "late")
    }
}

private class HangingLookalikeLookup : SiteLookup {
    override fun feedsReady(): Boolean = false
    override suspend fun dns(host: String): DnsAnswer {
        delay(Long.MAX_VALUE)
        return DnsAnswer(true, false, "late")
    }
    override suspend fun redirects(url: String) = RedirectAnswer(listOf(url), url, false, url)
    override suspend fun rdap(host: String) = RdapAnswer(10, "R", false, "young")
    override suspend fun tls(host: String) = TlsAnswer("CA", "2020", false, "cert", certAgeDays = 400, firstSeenDays = 400)
    override suspend fun lists(host: String) = ListAnswer(null, false, "feeds loading")
    override suspend fun safeBrowsing(url: String, apiKey: String?) = SafeBrowsingAnswer(false, "late")
}
