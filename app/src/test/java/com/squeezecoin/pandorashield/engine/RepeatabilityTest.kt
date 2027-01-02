package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Test

class RepeatabilityTest {
    @Test
    fun flakyNetworkDoesNotFlipVerdictsAcrossThreeRuns() = runBlocking<Unit> {
        val urls = listOf(
            "https://teneo-protocol.app",
            "https://cureonpump.fun",
            "https://phantom.app",
            "https://un.org",
            "https://claim.example",
        )
        val first = urls.associateWith { url -> scan(url) }
        repeat(2) {
            urls.forEach { url ->
                assertThat(scan(url)).isEqualTo(first.getValue(url))
            }
        }
        assertThat(first.getValue("https://claim.example")).isNotEqualTo(GateVerdict.CLEAR)
    }

    private suspend fun scan(url: String): GateVerdict {
        val engine = SiteVerdictEngine(FlakyLookup(url))
        return engine.verify(url).gate()
    }

    /** Same flake schedule every run: RDAP fails, so the verdict cannot fall through to CLEAR. */
    private class FlakyLookup(private val url: String) : SiteLookup {
        override suspend fun dns(host: String) = DnsAnswer(true, false, "resolved")
        override suspend fun redirects(url: String) = RedirectAnswer(listOf(url), url, false, url)
        override suspend fun rdap(host: String) = RdapAnswer(null, null, true, "RDAP flake")
        override suspend fun tls(host: String) = TlsAnswer("CA", "2026", false, "cert", certAgeDays = 40, firstSeenDays = 40)
        override suspend fun lists(host: String) = ListAnswer(null, true, "lists off")
        override suspend fun safeBrowsing(url: String, apiKey: String?) =
            SafeBrowsingAnswer(false, "Safe Browsing not configured", skipped = true)
        override suspend fun page(url: String) = PageAnswer("", "", false, "page skipped", skipped = true)
    }
}
