package com.squeezecoin.pandorashield.engine

import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class ClearRecheck40Test {
    @Before
    fun load() {
        val file = listOf(File("src/main/assets/official-domains.json"), File("app/src/main/assets/official-domains.json")).first { it.exists() }
        OfficialBrands.load(file.readText())
    }

    @Test
    fun recheckListsOffClears() = runBlocking<Unit> {
        assumeTrue(System.getenv("LIVE_SCAN") == "1")
        val urls = File("/tmp/live_feed_results.csv").readLines().drop(1).mapNotNull { line ->
            val parts = line.split(",", limit = 5)
            if (parts.size >= 4 && (parts[3] == "CLEAR" || parts[3] == "PASS")) parts[1] else null
        }
        val live = LiveSiteLookup(File("/tmp/pandora-live-feeds").apply { mkdirs() })
        val off = SiteVerdictEngine(ListsOffLookup(live), verdictTimeoutMs = 20_000, rdapTimeoutMs = 8_000, tlsTimeoutMs = 6_000)
        var clear = 0
        urls.forEach { url ->
            val report = off.verify(url)
            println("${report.gate()} $url ${report.why}")
            if (report.gate() == GateVerdict.CLEAR || report.gate() == GateVerdict.PASS) clear++
        }
        println("recheck n=${urls.size} still_clear=$clear")
    }
}
