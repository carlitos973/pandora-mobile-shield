package com.squeezecoin.pandorashield.engine

import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class CoinbaseWalletLiveTest {
    @Before
    fun load() {
        OfficialBrands.load(File("src/main/assets/official-domains.json").takeIf { it.exists() }?.readText()
            ?: File("app/src/main/assets/official-domains.json").readText())
    }

    @Test
    fun coinbaseWalletIsNotABaseCopycat() = runBlocking<Unit> {
        assumeTrue(System.getenv("LIVE_SCAN") == "1")
        val live = LiveSiteLookup(File("/tmp/pandora-live-feeds").apply { mkdirs() })
        val report = SiteVerdictEngine(live).verify("https://www.coinbase.com/wallet")
        println("${report.gate()} final=${report.finalUrl} host=${report.host} ${report.why}")
        check(report.gate() != GateVerdict.BLOCK && report.gate() != GateVerdict.HOLD) { report.why }
    }
}
