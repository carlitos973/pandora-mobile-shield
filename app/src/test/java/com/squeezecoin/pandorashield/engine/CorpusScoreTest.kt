package com.squeezecoin.pandorashield.engine

import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class CorpusScoreTest {
    @Before
    fun loadRegistry() {
        val json = listOf(
            File("src/main/assets/official-domains.json"),
            File("app/src/main/assets/official-domains.json"),
        ).first { it.exists() }.readText()
        OfficialBrands.load(json)
    }

    @Test
    fun scoreHeldOutCorpus() = runBlocking<Unit> {
        assumeTrue(System.getProperty("LIVE_SCAN") == "1" || System.getenv("LIVE_SCAN") == "1")
        val phish = readUrls("corpus-phish.txt")
        val legit = readUrls("corpus-legit.txt")
        val dir = File("/tmp/pandora-live-feeds").apply { mkdirs() }
        val live = LiveSiteLookup(dir)
        live.refreshFeeds()
        val on = SiteVerdictEngine(live, verdictTimeoutMs = 20_000, rdapTimeoutMs = 8_000, tlsTimeoutMs = 6_000)
        val off = SiteVerdictEngine(ListsOffLookup(live), verdictTimeoutMs = 20_000, rdapTimeoutMs = 8_000, tlsTimeoutMs = 6_000)
        val csv = File("/tmp/corpus_results.csv")
        csv.writeText("set,lists,url,label,gate,why\n")
        fun caught(gate: GateVerdict) = gate == GateVerdict.HOLD || gate == GateVerdict.BLOCK
        var phishOff = 0
        var phishOn = 0
        var legitBlock = 0
        var legitHold = 0
        phish.forEach { url ->
            val offReport = off.verify(url)
            val onReport = on.verify(url)
            if (caught(offReport.gate())) phishOff++
            if (caught(onReport.gate())) phishOn++
            csv.appendText(row("phish", "off", url, offReport))
            csv.appendText(row("phish", "on", url, onReport))
        }
        legit.forEach { url ->
            val offReport = off.verify(url)
            val onReport = on.verify(url)
            if (onReport.gate() == GateVerdict.BLOCK) legitBlock++
            if (onReport.gate() == GateVerdict.HOLD) legitHold++
            csv.appendText(row("legit", "off", url, offReport))
            csv.appendText(row("legit", "on", url, onReport))
        }
        val summary = "phish=${phish.size} legit=${legit.size} catch_off=$phishOff catch_on=$phishOn legit_block=$legitBlock legit_hold=$legitHold\n"
        File("/tmp/corpus_summary.txt").writeText(summary)
        println(summary)
        csv.copyTo(File("/tmp/corpus_results_copy.csv"), overwrite = true)
    }

    private fun row(set: String, lists: String, url: String, report: SiteReport): String {
        val why = report.why.replace("\"", "'").replace("\n", " ")
        return "$set,$lists,$url,${report.label},${report.gate()},\"$why\"\n"
    }

    private fun readUrls(name: String): List<String> {
        val file = listOf(File("src/test/resources/$name"), File("app/src/test/resources/$name")).first { it.exists() }
        return file.readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
    }
}

internal class ListsOffLookup(private val inner: LiveSiteLookup) : SiteLookup {
    override suspend fun dns(host: String) = inner.dns(host)
    override suspend fun redirects(url: String) = inner.redirects(url)
    override suspend fun rdap(host: String) = inner.rdap(host)
    override suspend fun tls(host: String) = inner.tls(host)
    override suspend fun lists(host: String) = ListAnswer(null, true, "lists off")
    override suspend fun safeBrowsing(url: String, apiKey: String?) =
        SafeBrowsingAnswer(false, "Safe Browsing not configured", skipped = true)
    override suspend fun page(url: String) = inner.page(url)
    override fun listVersion() = "lists-off"
    override fun feedsReady() = true
}
