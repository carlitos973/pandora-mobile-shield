package com.squeezecoin.pandorashield.engine

import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/** Live scan of the locked hosts. Skipped when LIVE_SCAN is unset so CI stays mocked. */
class LiveLockedScanTest {
    @Before
    fun loadRegistry() {
        val json = listOf(
            File("src/main/assets/official-domains.json"),
            File("app/src/main/assets/official-domains.json"),
        ).first { it.exists() }.readText()
        OfficialBrands.load(json)
    }

    @Test
    fun lockedHostsPrintLiveVerdicts() = runBlocking {
        assumeTrue(System.getProperty("LIVE_SCAN") == "1" || System.getenv("LIVE_SCAN") == "1")
        val dir = File("/tmp/pandora-live-feeds").apply { mkdirs() }
        val lookup = LiveSiteLookup(dir)
        lookup.refreshFeeds()
        val engine = SiteVerdictEngine(lookup, verdictTimeoutMs = 20_000, rdapTimeoutMs = 8_000, tlsTimeoutMs = 6_000)
        val out = File("/tmp/live-locked.txt")
        out.writeText("")
        listOf(
            "https://teneo-protocol.app",
            "https://teneo-protocol.ai",
            "https://teneo.pro",
            "https://cureonpump.fun",
            "https://interlinkswaps.pages.dev",
        ).forEach { url ->
            val report = engine.verify(url)
            val line = buildString {
                append(url).append('\n')
                append("label=").append(report.label)
                append(" gate=").append(report.gate())
                append(" headline=").append(report.headline()).append('\n')
                append("why=").append(report.why).append('\n')
                append("receipt=").append(report.receiptText()).append('\n')
                append("feeds=").append(lookup.listVersion()).append('\n')
            }
            out.appendText(line + "\n")
            println(line)
        }
    }
}
