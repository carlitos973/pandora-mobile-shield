package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import com.squeezecoin.pandorashield.call.CellularScreening
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Test

/** Site is up with a valid certificate. Only the redirect target, list hits and age vary. */
private class Up(val to: (String) -> String = { it }, val listed: Set<String> = emptySet(), val age: Int? = 800) : SiteLookup {
    override suspend fun dns(host: String) = DnsAnswer(true, false, "resolved")
    override suspend fun redirects(url: String) = to(url).let { RedirectAnswer(listOf(url, it).distinct(), it, false, "$url -> $it") }
    override suspend fun rdap(host: String) = RdapAnswer(age, null, age == null, if (age == null) "RDAP failed" else "$age days")
    override suspend fun tls(host: String) = TlsAnswer("CA", "2026", false, "cert", certAgeDays = 40, firstSeenDays = 400)
    override suspend fun lists(host: String) = ListAnswer(host.takeIf { it in listed }, true, "")
    override suspend fun safeBrowsing(url: String, apiKey: String?) = SafeBrowsingAnswer(false, "", skipped = true)
}

class ReviewRegressionTest {
    private fun gate(url: String, up: SiteLookup) = runBlocking { SiteVerdictEngine(up).verify(url).gate() }

    @Test fun c1_rdapWorks() = runBlocking<Unit> { assertThat(LiveSiteLookup().rdap("google.com").failed).isFalse() } // network
    @Test fun c1_unknownAgeIsNotClear() { assertThat(gate("https://teneo-protocol.app", Up(age = null))).isNotEqualTo(GateVerdict.CLEAR) }
    @Test fun c2_metaMaskFeedIsTheLiveBranch() { assertThat(LiveSiteLookup.LIST_URLS.none { "/master/" in it }).isTrue() }
    @Test fun c3_bounceToGoogleIsNotLegit() { assertThat(gate("https://1inch.sushi-earn.top", Up({ "https://www.google.com/" }))).isNotEqualTo(GateVerdict.PASS) }
    @Test fun c4_anyTldIsALink() { assertThat(Extractor.links("https://airdrop-jup.vip")).hasSize(1) }
    @Test fun c4_uncheckedDomainNeverPasses() = runBlocking<Unit> {
        val engine = PandoraEngine(blocklist = { emptyList() }, allowlist = { emptyList() })
        assertThat(engine.scanText("https://airdrop-jup.vip", ScanKind.MANUAL).gate).isNotEqualTo(GateVerdict.PASS)
    }
    @Test fun c5_finalHostIsListChecked() { assertThat(gate("https://promo.example", Up({ "https://drainer.example/" }, setOf("drainer.example")))).isEqualTo(GateVerdict.BLOCK) }
    @Test fun c7_homoglyphIsNotRewritten() { assertThat(Extractor.links("https://un\u0456swap.org").first().host).isNotEqualTo("uniswap.org") }
    @Test fun c8_telegramUserNamedLoginIsNotOfficial() { assertThat(gate("https://t.me/login_phantom_support_bot", Up())).isNotEqualTo(GateVerdict.PASS) }
    @Test fun c10_stirPassedIsNotTrusted() { assertThat(CallRules.decide("+12025550188", CallRules.VERIFICATION_PASSED, 34, emptyList(), emptyList()).gate).isNotEqualTo(GateVerdict.PASS) }
    @Test fun c11_balanceOutflowIsNotPass() {
        val drained = TxSimulation("base64", "Victim", listOf(SolanaTx.TOKEN), emptyList(), listOf(TxFinding("ok", "sim_clean", "")), listOf(BalanceDiff("Victim / USDC", "SPL", "5000", "0", "-5000")), emptyList(), null, true)
        assertThat(TxSimulator().gate(drained, false).first).isNotEqualTo(GateVerdict.PASS)
    }
    @Test fun c12_singleWalletLpIsNotLocked() = runBlocking<Unit> { assertThat(LpLockChecker(SolanaRpcClient()).check("HW9W14rUK3n6p8fZeuE4HTmyPmxzJ2xnTLNjMEK4Cwka").status).isNotEqualTo("locked") } // network
    @Test fun h1_brandOffItsOwnDomainIsACopycat() {
        listOf("phantom.wallet-verify.xyz", "metamask.io.restore-wallet.app", "app.phantom-wallet.xyz", "coinbase.claims", "teneo-protocol.app").forEach { assertThat(SiteAllowlist.lookalikeOf(it)).isNotNull() }
    }
    @Test fun h2_ordinarySitesAreNotCopycats() { listOf("finance.yahoo.com", "googleapis.com", "kentuckyderby.com").forEach { assertThat(SiteAllowlist.lookalikeOf(it)).isNull() } }
    @Test fun h3_cacheDoesNotAnswerForAnotherPath() = runBlocking<Unit> {
        val engine = SiteVerdictEngine(Up({ if ("bait" in it) it else "https://oginstagram.com/login" }))
        engine.verify("https://linkhub.example/bait")
        assertThat(engine.verify("https://linkhub.example/claim").finalUrl).isEqualTo("https://oginstagram.com/login")
    }
    @Test fun h8_foreignNumberIsNotAUsContact() { assertThat(CallRules.numbersMatch(CellularScreening.numberFromHandle("+6591234567")!!, "+1 659 123 4567")).isFalse() }
    @Test fun h12_hashMatchesCanonicalJs() { assertThat(ReceiptCanonical.canon(JSONObject().put("p", 0.00001234))).isEqualTo("{\"p\":0.00001234}") }
    @Test fun m1_portAndWwwSurvive() {
        assertThat(Extractor.links("https://site.com:8443/claim").first().url).contains(":8443")
        assertThat(Extractor.links("https://www.site.com/claim").first().url).contains("www.")
    }
}
