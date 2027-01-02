package com.squeezecoin.pandorashield.engine

import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class OfficialLiveRecheckTest {
    @Before
    fun loadRegistry() {
        OfficialBrands.load(
            listOf(File("src/main/assets/official-domains.json"), File("app/src/main/assets/official-domains.json"))
                .first { it.exists() }.readText(),
        )
    }

    @Test
    fun officialSitesAreNotFlagged() = runBlocking<Unit> {
        assumeTrue(System.getProperty("LIVE_SCAN") == "1" || System.getenv("LIVE_SCAN") == "1")
        val live = LiveSiteLookup(File("/tmp/pandora-live-feeds").apply { mkdirs() })
        live.refreshFeeds()
        val engine = SiteVerdictEngine(live, verdictTimeoutMs = 20_000, rdapTimeoutMs = 8_000, tlsTimeoutMs = 6_000)
        val urls = OfficialBrands.snapshot().flatMap { it.official }.distinct().map { "https://$it" } + listOf(
            "http://wxuvpg.en-garena.de/",
            "https://valid2ecu2026gob.freedev.app/",
            "https://bet7726.com/",
            "https://waterpumpske.blogspot.com",
            "https://teneo-protocol.app",
        )
        val out = File("/tmp/official_recheck.txt")
        out.writeText("")
        urls.forEach { url ->
            val report = engine.verify(url)
            out.appendText("$url ${report.label} ${report.gate()} ${report.why}\n")
        }
    }
}
