package com.squeezecoin.pandorashield.engine

import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class HeldOutClearRecheckTest {
    @Before
    fun loadRegistry() {
        val json = listOf(
            File("src/main/assets/official-domains.json"),
            File("app/src/main/assets/official-domains.json"),
        ).first { it.exists() }.readText()
        OfficialBrands.load(json)
    }

    @Test
    fun recheckClearHeldOutUrls() = runBlocking<Unit> {
        assumeTrue(System.getenv("LIVE_SCAN") == "1")
        val urls = listOf(
            "https://0g.sushi-earn.top",
            "https://1inch.app",
            "https://1inch.exchange.aqanu.org",
            "https://1inch.sushi-earn.top",
            "https://adi.sushi-earn.top",
            "https://auralab.gt.tc",
        )
        val live = LiveSiteLookup(File("/tmp/pandora-live-feeds").apply { mkdirs() })
        val off = SiteVerdictEngine(ListsOffLookup(live), verdictTimeoutMs = 20_000, rdapTimeoutMs = 8_000, tlsTimeoutMs = 6_000)
        urls.forEach { url ->
            val report = off.verify(url)
            println("${report.gate()} ${report.label} start=$url final=${report.finalUrl} host=${report.host} ${report.why}")
        }
    }
}
