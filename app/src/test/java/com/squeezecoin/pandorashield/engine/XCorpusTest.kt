package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test
import java.io.File

class XCorpusTest {
    @Before
    fun loadRegistry() {
        val json = listOf(
            File("src/main/assets/official-domains.json"),
            File("app/src/main/assets/official-domains.json"),
        ).first { it.exists() }.readText()
        OfficialBrands.load(json)
    }

    @Test
    fun scamAndOfficialCorpusWithLockedCases() = runBlocking<Unit> {
        val scamDir = corpus("scam")
        val legitDir = corpus("legit")
        val scam = scamDir.listFiles { f -> f.extension == "json" }!!.sortedBy { it.name }
        val legit = legitDir.listFiles { f -> f.extension == "json" }!!.sortedBy { it.name }
        assertThat(scam.size).isAtLeast(30)
        assertThat(legit.size).isAtLeast(30)

        val scanner = XScanner(
            client = FixtureClient(scam + legit),
            sites = SiteVerdictEngine(CorpusLookup()),
            ocr = XImageOcr { "" },
        )
        var scamCaught = 0
        var officialOk = 0
        val rows = StringBuilder("set,file,gate,headline,why\n")
        scam.forEach { file ->
            val report = scanner.scan(urlOf(file))
            if (report.gate == GateVerdict.BLOCK || report.gate == GateVerdict.HOLD) scamCaught++
            rows.append("scam,${file.name},${report.gate},${report.headline},\"${report.why.replace("\"", "'")}\"\n")
        }
        legit.forEach { file ->
            val report = scanner.scan(urlOf(file))
            if (report.gate != GateVerdict.BLOCK) officialOk++
            rows.append("official,${file.name},${report.gate},${report.headline},\"${report.why.replace("\"", "'")}\"\n")
        }
        File("/tmp/x_corpus_results.csv").writeText(rows.toString())
        val summary = "scam n=${scam.size} caught=$scamCaught official n=${legit.size} not_blocked=$officialOk"
        File("/tmp/x_corpus_summary.txt").writeText(summary)
        println(summary)

        val cumbee = scanner.scan("https://x.com/CumbeeSean/status/2139093591402090974")
        assertThat(cumbee.gate).isEqualTo(GateVerdict.BLOCK)
        assertThat(cumbee.headline).isEqualTo("Not trusted")
        val teneo = scanner.scan("https://x.com/teneo_protocol/status/2138254352716292525")
        assertThat(teneo.headline).isEqualTo("Official")
        assertThat(teneo.gate).isEqualTo(GateVerdict.PASS)
        assertThat(scamCaught).isEqualTo(scam.size)
        assertThat(officialOk).isEqualTo(legit.size)
    }

    private fun corpus(kind: String): File = listOf(
        File("src/test/resources/x-corpus/$kind"),
        File("app/src/test/resources/x-corpus/$kind"),
    ).first { it.isDirectory }

    private fun urlOf(file: File): String {
        val tweet = org.json.JSONObject(file.readText()).getJSONObject("tweet")
        return tweet.getString("url")
    }

    private class FixtureClient(files: List<File>) : XPostClient {
        private val byId = files.associate { file ->
            val id = org.json.JSONObject(file.readText()).getJSONObject("tweet").getString("id")
            id to file.readText()
        }
        override suspend fun fetchPost(handle: String?, statusId: String): XFetch =
            parseFx(byId[statusId], "fixture")
        override suspend fun fetchProfile(handle: String): XFetch =
            XFetch(null, true, "profile fixture missing", "fixture")
    }

    /** Mocked network: official hosts pass, the Teneo fake is blocked, everything else holds. */
    private class CorpusLookup : SiteLookup {
        override suspend fun dns(host: String) = DnsAnswer(true, false, "resolved")
        override suspend fun redirects(url: String): RedirectAnswer {
            val final = when {
                url.contains("t.co/ZSv3uwQjPi") -> "https://teneo-protocol.app"
                url.contains("teneo-protocol.app") -> "https://teneo-protocol.app"
                else -> url
            }
            return RedirectAnswer(listOf(url, final).distinct(), final, false, final)
        }
        override suspend fun rdap(host: String): RdapAnswer {
            val official = OfficialBrands.official(host) || SiteAllowlist.matches(host)
            val age = if (official) 400 else 2
            return RdapAnswer(age, "2020-01-01", false, "rdap")
        }
        override suspend fun tls(host: String) = TlsAnswer("CA", "2026", false, "cert", certAgeDays = 40, firstSeenDays = 400)
        override suspend fun lists(host: String) = ListAnswer(null, true, "lists off")
        override suspend fun safeBrowsing(url: String, apiKey: String?) =
            SafeBrowsingAnswer(false, "Safe Browsing not configured", skipped = true)
        override suspend fun page(url: String) = PageAnswer("Official", "<html>ok</html>", false, "page")
    }
}
