package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class SiteVerdictBatchTest {
    @Test
    fun seventySixConcurrentLinksOverTenHostsRunExactlyTenChecks() = runBlocking<Unit> {
        val lookup = DelayedCountingLookup(delayMs = 40)
        val engine = SiteVerdictEngine(lookup)
        val urls = liveBurstUrls()
        assertThat(urls).hasSize(76)
        val reports = coroutineScope {
            urls.map { url ->
                async(Dispatchers.Default) { engine.verify(url) }
            }.awaitAll()
        }
        assertThat(reports).hasSize(76)
        assertThat(lookup.checkCount.get()).isEqualTo(10)
        assertThat(engine.networkCalls).isEqualTo(76)
        reports.zip(urls).forEach { (report, url) ->
            val host = Extractor.coalesceHost(url)
            assertThat(report.label).isEqualTo(expectedLabel(host))
            assertThat(report.label).isNotEqualTo(SiteLabel.NOT_VERIFIED)
            assertThat(report.why).isNotEmpty()
        }
        assertThat(urls.count { Extractor.coalesceHost(it) == "youtube.com" }).isEqualTo(36)
        assertThat(reports.filter { Extractor.coalesceHost(it.url) == "oginstagram.com" }.all { it.label == SiteLabel.SUSPICIOUS }).isTrue()
        assertThat(reports.filter { Extractor.coalesceHost(it.url) == "youtube.com" }.all { it.why.contains("Allowlisted (Pandora safe list)") }).isTrue()
    }

    @Test
    fun hostKeyNormalizationCases() {
        assertThat(Extractor.coalesceHost("https://WWW.YouTube.com./watch?v=1")).isEqualTo("youtube.com")
        assertThat(Extractor.coalesceHost("https://youtube.com:443/watch")).isEqualTo("youtube.com")
        assertThat(Extractor.coalesceHost("youtube.com.")).isEqualTo("youtube.com")
        assertThat(Extractor.coalesceHost("https://youtube.com/")).isEqualTo("youtube.com")
        assertThat(Extractor.coalesceUrl("https://YouTube.com/watch?v=abc&utm_source=x&fbclid=1&gclid=2&si=zzz"))
            .isEqualTo("https://youtube.com/watch?v=abc")
        assertThat(Extractor.coalesceHost("https://oginstagram.com/login")).isEqualTo("oginstagram.com")
        assertThat(Extractor.coalesceHost("https://instagram.com/login")).isEqualTo("instagram.com")
        assertThat(Extractor.coalesceHost("https://oginstagram.com")).isNotEqualTo(Extractor.coalesceHost("https://instagram.com"))
        assertThat(Extractor.coalesceHost("https://cdn.discordapp.com/a")).isEqualTo("cdn.discordapp.com")
        assertThat(Extractor.coalesceHost("https://cdn.discordapp.com/a")).isNotEqualTo("discord.com")
    }

    @Test
    fun normalizedHostsShareOneInflightCheck() = runBlocking<Unit> {
        val lookup = DelayedCountingLookup(delayMs = 30)
        val engine = SiteVerdictEngine(lookup)
        val reports = coroutineScope {
            listOf(
                "https://WWW.YouTube.com./watch?v=1&utm_campaign=a",
                "https://youtube.com:443/watch?v=2&fbclid=b",
                "https://youtube.com/watch?si=c",
            ).map { url -> async(Dispatchers.Default) { engine.verify(url) } }.awaitAll()
        }
        assertThat(lookup.checkCount.get()).isEqualTo(1)
        assertThat(reports.map { it.label }.toSet()).containsExactly(SiteLabel.LEGIT)
    }

    private fun liveBurstUrls(): List<String> {
        val counts = linkedMapOf(
            "youtube.com" to 36,
            "x.com" to 6,
            "oginstagram.com" to 6,
            "instagram.com" to 6,
            "tiktok.com" to 4,
            "disboard.org" to 4,
            "bk.com" to 2,
            "cdn.discordapp.com" to 2,
            "un.org" to 2,
            "discord.gg" to 8,
        )
        val urls = mutableListOf<String>()
        counts.forEach { (host, n) ->
            repeat(n) { index -> urls += "https://$host/path/$index" }
        }
        return urls
    }

    private fun expectedLabel(host: String): SiteLabel = when (host) {
        "oginstagram.com" -> SiteLabel.SUSPICIOUS
        "disboard.org", "bk.com", "cdn.discordapp.com", "un.org" -> SiteLabel.NO_RED_FLAGS
        "discord.gg" -> SiteLabel.SUSPICIOUS
        else -> SiteLabel.LEGIT
    }
}

internal class DelayedCountingLookup(
    private val delayMs: Long,
    private val ageDays: Int = 800,
) : SiteLookup {
    val checkCount = AtomicInteger(0)
    private val seen = ConcurrentHashMap.newKeySet<String>()

    override suspend fun dns(host: String): DnsAnswer {
        delay(delayMs)
        if (seen.add(host)) checkCount.incrementAndGet()
        return DnsAnswer(true, false, "resolved")
    }

    override suspend fun redirects(url: String) = RedirectAnswer(listOf(url), url, false, url)
    override suspend fun rdap(host: String) = RdapAnswer(ageDays, "Registrar", false, "registered $ageDays days ago")
    override suspend fun tls(host: String) = TlsAnswer("Google Trust Services", "2024", false, "cert Google Trust Services", certAgeDays = 400, firstSeenDays = 400)
    override suspend fun lists(host: String) = ListAnswer(null, true, "no list hit")
    override suspend fun safeBrowsing(url: String, apiKey: String?) =
        SafeBrowsingAnswer(false, "Safe Browsing not configured", skipped = true)
}
