package com.squeezecoin.pandorashield.engine

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class LiveFeedScoreTest {
    @Before
    fun loadRegistry() {
        val json = listOf(
            File("src/main/assets/official-domains.json"),
            File("app/src/main/assets/official-domains.json"),
        ).first { it.exists() }.readText()
        OfficialBrands.load(json)
    }

    @Test
    fun scoreOpenPhishAndSealListsOff() = runBlocking<Unit> {
        assumeTrue(System.getProperty("LIVE_SCAN") == "1" || System.getenv("LIVE_SCAN") == "1")
        val limit = System.getenv("LIVE_LIMIT")?.toIntOrNull()
        val open = File("/tmp/openphish.txt").readLines().map { it.trim() }.filter { it.startsWith("http") }.let { if (limit != null) it.take(limit) else it }
        val sealJson = JSONObject(File("/tmp/scam-lists/seal_phishfeed_crypto.json").readText())
        val hosts = sealJson.getJSONArray("hosts")
        val seal = (0 until hosts.length()).map { hosts.getJSONObject(it).getString("host") }.let { if (limit != null) it.take(limit) else it }
        val live = LiveSiteLookup(File("/tmp/pandora-live-feeds").apply { mkdirs() })
        val off = SiteVerdictEngine(ListsOffLookup(live), verdictTimeoutMs = 20_000, rdapTimeoutMs = 8_000, tlsTimeoutMs = 6_000)
        val csv = File("/tmp/live_feed_results.csv")
        csv.writeText("set,url,label,gate,why\n")
        suspend fun score(name: String, urls: List<String>): String {
            var caught = 0
            var clear = 0
            urls.forEach { raw ->
                val url = if (raw.startsWith("http")) raw else "https://$raw"
                val report = off.verify(url)
                val gate = report.gate()
                if (gate == GateVerdict.HOLD || gate == GateVerdict.BLOCK) caught++
                if (gate == GateVerdict.CLEAR || gate == GateVerdict.PASS) clear++
                val why = report.why.replace("\"", "'").replace("\n", " ")
                csv.appendText("$name,$url,${report.label},$gate,\"$why\"\n")
            }
            val pct = if (urls.isEmpty()) 0.0 else 100.0 * caught / urls.size
            return "$name n=${urls.size} caught=$caught clear_or_pass=$clear catch_pct=${"%.1f".format(pct)}"
        }
        val mm = File("/tmp/heldout-mm.txt").takeIf { it.exists() }?.readLines()?.map { it.trim() }?.filter { it.startsWith("http") }.orEmpty()
        val ss = File("/tmp/heldout-ss.txt").takeIf { it.exists() }?.readLines()?.map { it.trim() }?.filter { it.startsWith("http") }.orEmpty()
        val summary = score("openphish", open) + "\n" + score("seal", seal) + "\n" +
            score("metamask-48h", mm) + "\n" + score("scamsniffer-48h", ss) + "\n"
        File("/tmp/live_feed_summary.txt").writeText(summary)
        println(summary)
    }
}
