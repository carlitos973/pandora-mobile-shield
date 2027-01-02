package com.squeezecoin.pandorashield.engine

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class ReleaseGateLiveTest {
    @Before
    fun loadRegistry() {
        OfficialBrands.load(
            listOf(File("src/main/assets/official-domains.json"), File("app/src/main/assets/official-domains.json"))
                .first { it.exists() }.readText(),
        )
    }

    @Test
    fun liveListedSitesAndOfficialRegistry() = runBlocking<Unit> {
        assumeTrue(System.getProperty("LIVE_SCAN") == "1" || System.getenv("LIVE_SCAN") == "1")
        val open = File("/tmp/openphish.txt").readLines().map { it.trim() }.filter { it.startsWith("http") }
        val sealJson = JSONObject(File("/tmp/scam-lists/seal_phishfeed_crypto.json").readText())
        val hosts = sealJson.getJSONArray("hosts")
        val seal = (0 until hosts.length()).map { "https://" + hosts.getJSONObject(it).getString("host") }
        val official = OfficialBrands.snapshot().flatMap { brand -> brand.official.map { "https://$it" } }.distinct()
        val live = LiveSiteLookup(File("/tmp/pandora-live-feeds").apply { mkdirs() })
        live.refreshFeeds()
        val engine = SiteVerdictEngine(live, verdictTimeoutMs = 20_000, rdapTimeoutMs = 8_000, tlsTimeoutMs = 6_000)
        val csv = File("/tmp/release_gate.csv")
        csv.writeText("set,url,label,gate,why\n")
        fun score(name: String, urls: List<String>): Triple<Int, Int, Int> {
            var clear = 0
            var pass = 0
            var flagged = 0
            urls.forEach { url ->
                val report = kotlinx.coroutines.runBlocking { engine.verify(url) }
                val gate = report.gate()
                if (gate == GateVerdict.CLEAR) clear++
                if (gate == GateVerdict.PASS) pass++
                if (gate == GateVerdict.HOLD || gate == GateVerdict.BLOCK) flagged++
                val why = report.why.replace("\"", "'").replace("\n", " ")
                csv.appendText("$name,$url,${report.label},$gate,\"$why\"\n")
            }
            return Triple(clear, pass, flagged)
        }
        val openScore = score("openphish", open)
        val sealScore = score("seal", seal)
        val officialScore = score("official", official)
        val listed = open.size + seal.size
        val clear = openScore.first + sealScore.first
        val pass = openScore.second + sealScore.second
        val summary = buildString {
            appendLine("openphish n=${open.size} clear=${openScore.first} pass=${openScore.second} flagged=${openScore.third}")
            appendLine("seal n=${seal.size} clear=${sealScore.first} pass=${sealScore.second} flagged=${sealScore.third}")
            appendLine("listed n=$listed clear=$clear pass=$pass clear_pct=${"%.1f".format(100.0 * clear / listed)}")
            appendLine("official n=${official.size} clear=${officialScore.first} pass=${officialScore.second} flagged=${officialScore.third}")
        }
        File("/tmp/release_gate_summary.txt").writeText(summary)
        println(summary)
    }
}
