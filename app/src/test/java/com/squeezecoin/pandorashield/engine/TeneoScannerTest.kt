package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test
import java.io.File

class TeneoScannerTest {
    @Before
    fun loadRegistry() {
        val json = listOf(
            File("src/main/assets/official-domains.json"),
            File("app/src/main/assets/official-domains.json"),
        ).first { it.exists() }.readText()
        OfficialBrands.load(json)
    }

    @Test
    fun teneoProtocolAppIsBlocked() = runBlocking<Unit> {
        val report = SiteVerdictEngine(TeneoLookup(ageDays = 1, wallet = true)).verify("https://teneo-protocol.app")
        assertThat(report.label).isEqualTo(SiteLabel.SCAM_BLOCKED)
        assertThat(report.gate()).isEqualTo(GateVerdict.BLOCK)
        assertThat(report.why).contains("Teneo")
        assertThat(report.why).contains("Teneo")
        assertThat(report.why).contains("wallet-connect claim page")
    }

    @Test
    fun officialTeneoDomainsPass() = runBlocking<Unit> {
        val engine = SiteVerdictEngine(TeneoLookup(ageDays = 400, wallet = false))
        listOf("https://teneo-protocol.ai", "https://teneo.pro").forEach { url ->
            val report = engine.verify(url)
            assertThat(report.label).isAnyOf(SiteLabel.LEGIT, SiteLabel.NO_RED_FLAGS)
            assertThat(report.gate()).isNotEqualTo(GateVerdict.BLOCK)
            assertThat(report.why).doesNotContain("domain age unknown")
        }
    }

    @Test
    fun nxdomainIsHoldOrHigher() = runBlocking<Unit> {
        val report = SiteVerdictEngine(TeneoLookup(ageDays = 400, wallet = false, nxdomain = true))
            .verify("https://interlinkswaps.pages.dev")
        assertThat(report.gate()).isAnyOf(GateVerdict.HOLD, GateVerdict.BLOCK)
    }

    @Test
    fun rdapFailureIsHoldAndNeverClean() = runBlocking<Unit> {
        val report = SiteVerdictEngine(TeneoLookup(ageDays = null, wallet = false)).verify("https://aged-clean.example")
        assertThat(report.label).isEqualTo(SiteLabel.SUSPICIOUS)
        assertThat(report.gate()).isEqualTo(GateVerdict.HOLD)
        assertThat(report.why).contains("domain age unknown")
        assertThat(report.label).isNotEqualTo(SiteLabel.NO_RED_FLAGS)
    }
}

private class TeneoLookup(
    private val ageDays: Int?,
    private val wallet: Boolean,
    private val nxdomain: Boolean = false,
) : SiteLookup {
    override suspend fun dns(host: String) =
        if (nxdomain) DnsAnswer(false, true, "NXDOMAIN") else DnsAnswer(true, false, "DNS ok")

    override suspend fun redirects(url: String) = RedirectAnswer(listOf(url), url, false, url)

    override suspend fun rdap(host: String) =
        if (ageDays == null) RdapAnswer(null, null, true, "domain age unknown")
        else RdapAnswer(ageDays, "R", false, "registered $ageDays days ago")

    override suspend fun tls(host: String) = TlsAnswer("CA", "2026", false, "cert OK", certAgeDays = 400)

    override suspend fun lists(host: String) = ListAnswer(null, true, "no list hit")

    override suspend fun safeBrowsing(url: String, apiKey: String?) =
        SafeBrowsingAnswer(false, "Safe Browsing not configured", skipped = true)

    override suspend fun page(url: String): PageAnswer {
        if (!wallet) return PageAnswer("Teneo", "Teneo protocol", false, "page read")
        val html = """
            <html><head><title>TENEO Genesis Airdrop Checker</title></head>
            <body>Check your allocation and eligibility. Connect wallet.
            <script>window.ethereum</script> WalletConnect</body></html>
        """.trimIndent()
        return PageAnswer("TENEO Genesis Airdrop Checker", html, false, "page read")
    }
}
