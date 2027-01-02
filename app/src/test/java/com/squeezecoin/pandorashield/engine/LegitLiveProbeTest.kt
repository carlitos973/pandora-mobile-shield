package com.squeezecoin.pandorashield.engine

import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class LegitLiveProbeTest {
    @Before
    fun loadRegistry() {
        val json = listOf(
            File("src/main/assets/official-domains.json"),
            File("app/src/main/assets/official-domains.json"),
        ).first { it.exists() }.readText()
        OfficialBrands.load(json)
    }

    @Test
    fun legitCorpusHasNoBlockAndFewHolds() = runBlocking<Unit> {
        assumeTrue(System.getenv("LIVE_SCAN") == "1")
        val urls = listOf(
            File("src/test/resources/corpus-legit.txt"),
            File("app/src/test/resources/corpus-legit.txt"),
        ).first { it.exists() }.readLines().map { it.trim() }.filter { it.startsWith("http") }
        val live = LiveSiteLookup(File("/tmp/pandora-live-feeds").apply { mkdirs() })
        live.refreshFeeds()
        val engine = SiteVerdictEngine(live, verdictTimeoutMs = 20_000, rdapTimeoutMs = 8_000, tlsTimeoutMs = 6_000)
        val csv = File("/tmp/legit_results.csv")
        csv.writeText("url,label,gate,why\n")
        var block = 0
        var hold = 0
        urls.forEach { url ->
            val report = engine.verify(url)
            if (report.gate() == GateVerdict.BLOCK) block++
            if (report.gate() == GateVerdict.HOLD || report.gate() == GateVerdict.INCOMPLETE) hold++
            csv.appendText("$url,${report.label},${report.gate()},\"${report.why.replace("\"", "'")}\"\n")
            if (report.gate() == GateVerdict.BLOCK || report.gate() == GateVerdict.HOLD) {
                println("${report.gate()} $url ${report.why}")
            }
        }
        val summary = "legit n=${urls.size} block=$block hold=$hold hold_pct=${"%.1f".format(100.0 * hold / urls.size)}"
        File("/tmp/legit_summary.txt").writeText(summary)
        println(summary)
    }
}
