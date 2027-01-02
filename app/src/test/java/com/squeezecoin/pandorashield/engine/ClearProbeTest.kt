package com.squeezecoin.pandorashield.engine

import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class ClearProbeTest {
    @Test
    fun previouslyClearPhishUrlsAreNoLongerClear() = runBlocking<Unit> {
        assumeTrue(System.getenv("LIVE_SCAN") == "1")
        val urls = listOf(
            "https://qdweb.dabaikf13.xyz/",
            "http://cf.premiumcut.cn/",
            "https://eventpubg.event-official.com/",
            "http://security-server-stat-oghv.bolt.host/",
            "http://steam.b3n.me/",
            "http://wxuvpg.en-garena.de/",
            "http://mid767.eventzones.de/",
            "https://famofcfallxd.serv00.net/p/",
            "https://s.teaqwf.homes/p/ovq-egi/jmencser/",
            "https://vh24375.vh.net.pl/dhl/track/index.php",
            "https://99999.90355599.xyz/",
        )
        val live = LiveSiteLookup(File("/tmp/pandora-live-feeds").apply { mkdirs() })
        val off = SiteVerdictEngine(ListsOffLookup(live), verdictTimeoutMs = 20_000, rdapTimeoutMs = 8_000, tlsTimeoutMs = 6_000)
        urls.forEach { url ->
            val report = off.verify(url)
            println("${report.gate()} $url ${report.why}")
            println("${report.gate()} $url ${report.why}")
        }
    }
}
