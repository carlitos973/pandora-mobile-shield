package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import com.squeezecoin.pandorashield.data.HomeStats
import com.squeezecoin.pandorashield.data.ReceiptEntity
import kotlinx.coroutines.runBlocking
import org.junit.Test

class NeutralVerdictTest {
    @Test
    fun cleanUnlistedHostsAreNeutralNotSuspicious() = runBlocking<Unit> {
        val engine = SiteVerdictEngine(CleanLookup())
        listOf("un.org", "bk.com", "disboard.org", "cdn.discordapp.com").forEach { host ->
            val report = engine.verify("https://$host/path")
            assertThat(report.label).isEqualTo(SiteLabel.NO_RED_FLAGS)
            assertThat(report.headline()).isEqualTo("No red flags found")
            assertThat(report.gate()).isEqualTo(GateVerdict.CLEAR)
            assertThat(report.why).contains("No red flags found")
            assertThat(report.why).contains("not on safe list")
            assertThat(report.why).doesNotContain("Copycat")
            assertThat(report.label).isNotEqualTo(SiteLabel.SUSPICIOUS)
        }
        val failedAge = SiteVerdictEngine(CleanLookup(rdapFailed = true)).verify("https://un.org/path")
        assertThat(failedAge.label).isEqualTo(SiteLabel.SUSPICIOUS)
        assertThat(failedAge.gate()).isEqualTo(GateVerdict.HOLD)
        assertThat(failedAge.why).contains("domain age unknown")
    }

    @Test
    fun suspiciousReceiptNamesTheSignal() = runBlocking<Unit> {
        val copycat = SiteVerdictEngine(CleanLookup()).verify("https://oginstagram.com/reel/Dhp1CtDiSXF")
        assertThat(copycat.label).isEqualTo(SiteLabel.SUSPICIOUS)
        assertThat(copycat.why).contains("Copycat of instagram.com")

        val young = SiteVerdictEngine(CleanLookup(ageDays = 9)).verify("https://fresh.example")
        assertThat(young.label).isEqualTo(SiteLabel.SUSPICIOUS)
        assertThat(young.why).contains("registered 9 days ago")

        val nx = SiteVerdictEngine(CleanLookup(nxdomain = true)).verify("https://missing.example")
        assertThat(nx.label).isEqualTo(SiteLabel.SUSPICIOUS)
        assertThat(nx.why).contains("NXDOMAIN")

        val hops = SiteVerdictEngine(CleanLookup(chainSize = 6)).verify("https://hop.example")
        assertThat(hops.label).isEqualTo(SiteLabel.SUSPICIOUS)
        assertThat(hops.why).contains("risky redirect chain")

        val tls = SiteVerdictEngine(CleanLookup(tlsFailed = true)).verify("https://badcert.example")
        assertThat(tls.label).isEqualTo(SiteLabel.SUSPICIOUS)
        assertThat(tls.why).contains("TLS failed")
    }

    @Test
    fun redirectorsAndCdnShareOneDestinationPath() = runBlocking<Unit> {
        val resolved = SiteVerdictEngine(
            CleanLookup(
                finalByHost = mapOf(
                    "t.co" to "https://un.org/en",
                    "youtu.be" to "https://youtube.com/watch?v=1",
                ),
            ),
        )
        val twitter = resolved.verify("https://t.co/abc123")
        val youtube = resolved.verify("https://youtu.be/abc123")
        val cdn = resolved.verify("https://cdn.discordapp.com/attachments/1/2/image.png")
        assertThat(twitter.label).isEqualTo(SiteLabel.NO_RED_FLAGS)
        assertThat(twitter.why).contains("destination judged")
        assertThat(twitter.host).isEqualTo("un.org")
        assertThat(youtube.label).isEqualTo(SiteLabel.LEGIT)
        assertThat(youtube.why).contains("destination judged")
        assertThat(youtube.host).isEqualTo("youtube.com")
        assertThat(cdn.label).isEqualTo(SiteLabel.NO_RED_FLAGS)
        assertThat(cdn.why).doesNotContain("shortened/redirect link")

        val unresolved = SiteVerdictEngine(CleanLookup())
        val openTwitter = unresolved.verify("https://t.co/still-open")
        val openYoutube = unresolved.verify("https://youtu.be/still-open")
        assertThat(openTwitter.label).isEqualTo(openYoutube.label)
        assertThat(openTwitter.label).isEqualTo(SiteLabel.SUSPICIOUS)
        assertThat(openTwitter.gate()).isEqualTo(GateVerdict.HOLD)
        assertThat(openTwitter.why).contains("destination not resolved")
        assertThat(openYoutube.why).contains("destination not resolved")
        assertThat(openTwitter.why).contains("destination not resolved")
        assertThat(openTwitter.why).doesNotContain("un.org")

        val copycatHop = SiteVerdictEngine(
            CleanLookup(finalByHost = mapOf("t.co" to "https://oginstagram.com/login")),
        ).verify("https://t.co/copy")
        assertThat(copycatHop.label).isEqualTo(SiteLabel.SUSPICIOUS)
        assertThat(copycatHop.why).contains("Copycat of instagram.com")
        assertThat(copycatHop.host).isEqualTo("oginstagram.com")
    }

    @Test
    fun staleDefaultSuspiciousRowsAreQueuedForRejudge() {
        val stale = receipt(
            "un",
            "https://un.org",
            "Suspicious",
            "WHY: no scam-list hits · DNS ok · cert OK",
            "HOLD",
        )
        val copycat = receipt(
            "ogi",
            "https://oginstagram.com/login",
            "Suspicious",
            "WHY: Copycat of instagram.com · no scam-list hits · DNS ok · cert OK",
            "HOLD",
        )
        val pending = LinkReceiptRepair.pending(listOf(stale, copycat))
        assertThat(pending.map { it.receiptId }).containsExactly("un")
        assertThat(HomeStats.linkVerdict(stale.copy(headline = "No red flags found", gate = "CLEAR")))
            .isEqualTo("No red flags found")
    }

    private fun receipt(id: String, subject: String, headline: String, reason: String, gate: String) = ReceiptEntity(
        receiptId = id,
        hash = "h$id",
        kind = "LINK",
        gate = gate,
        pandoraVerdict = gate,
        subject = subject,
        reason = reason,
        headline = headline,
        json = "{}",
        createdAt = 1,
        sourceKind = "NOTIFY_LINK",
        packageName = "com.discord",
    )
}

private class CleanLookup(
    private val ageDays: Int? = 800,
    private val nxdomain: Boolean = false,
    private val chainSize: Int = 1,
    private val tlsFailed: Boolean = false,
    private val finalByHost: Map<String, String> = emptyMap(),
    private val rdapFailed: Boolean = false,
) : SiteLookup {
    override suspend fun dns(host: String) =
        if (nxdomain) DnsAnswer(false, true, "NXDOMAIN") else DnsAnswer(true, false, "resolved")

    override suspend fun redirects(url: String): RedirectAnswer {
        val host = Extractor.coalesceHost(url)
        val dest = finalByHost[host]
        if (dest != null) return RedirectAnswer(listOf(url, dest), dest, false, "$url -> $dest")
        if (chainSize > 1) {
            val chain = (1..chainSize).map { "$url/$it" }
            return RedirectAnswer(chain, chain.last(), chainSize > 5, chain.joinToString(" -> "))
        }
        return RedirectAnswer(listOf(url), url, false, url)
    }

    override suspend fun rdap(host: String) =
        if (rdapFailed) RdapAnswer(null, null, true, "RDAP failed")
        else RdapAnswer(ageDays, "Registrar", ageDays == null, "registered $ageDays days ago")
    override suspend fun tls(host: String) =
        if (tlsFailed) TlsAnswer(null, null, true, "TLS failed") else TlsAnswer("Test CA", "2020", false, "cert", certAgeDays = 400, firstSeenDays = 400)
    override suspend fun lists(host: String) = ListAnswer(null, true, "no list hit")
    override suspend fun safeBrowsing(url: String, apiKey: String?) =
        SafeBrowsingAnswer(false, "Safe Browsing not configured", skipped = true)
}
