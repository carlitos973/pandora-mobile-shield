package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import com.squeezecoin.pandorashield.call.CallJunkFilter
import com.squeezecoin.pandorashield.call.VoipCallParser
import com.squeezecoin.pandorashield.call.VoipNotificationFacts
import com.squeezecoin.pandorashield.data.ShieldRepository
import kotlinx.coroutines.runBlocking
import org.junit.Test

class GeminiLockTest {
    @org.junit.Before
    fun loadRegistry() {
        val json = listOf(
            java.io.File("src/main/assets/official-domains.json"),
            java.io.File("app/src/main/assets/official-domains.json"),
        ).first { it.exists() }.readText()
        OfficialBrands.load(json)
    }

    @Test
    fun publicSuffixKeepsAbusedTlds() {
        assertThat(PublicSuffix.registrable("claim.vip")).isTrue()
        assertThat(PublicSuffix.registrable("drop.lol")).isTrue()
        assertThat(PublicSuffix.registrable("wallet.cfd")).isTrue()
        assertThat(PublicSuffix.registrable("mint.bond")).isTrue()
        assertThat(Extractor.links("https://known-drainer.vip/claim")).isNotEmpty()
    }

    @Test
    fun homoglyphHostsStayPunycodeAndAreNotCleanedByReveal() {
        val link = Extractor.links("https://m\u0435tamask.io").single()
        assertThat(link.host).contains("xn--")
        assertThat(link.lookalike || link.punycode).isTrue()
        assertThat(link.host).isNotEqualTo("metamask.io")
    }

    @Test
    fun lookalikeCatchesTldSwapSubdomainAndTypo() {
        assertThat(SiteAllowlist.lookalikeOf("phantom.xyz")).isNotNull()
        assertThat(SiteAllowlist.lookalikeOf("coinbase.app")).isNotNull()
        assertThat(SiteAllowlist.lookalikeOf("phantom.evil.com")).isNotNull()
        assertThat(SiteAllowlist.lookalikeOf("claim.coinbase-verify.xyz")).isNotNull()
        assertThat(SiteAllowlist.lookalikeOf("cpanel.hqcoinbase.com")).isNotNull()
        assertThat(SiteAllowlist.lookalikeOf("phantom.app")).isNull()
        assertThat(SiteAllowlist.lookalikeOf("litecoin.org")).isNull()
        assertThat(SiteAllowlist.lookalikeOf("mozilla.org")).isNull()
        assertThat(SiteAllowlist.matches("sites.google.com")).isFalse()
        assertThat(SiteAllowlist.matches("docs.google.com")).isFalse()
        assertThat(SiteAllowlist.matches("discord.gg")).isFalse()
        assertThat(SiteAllowlist.matches("t.me")).isFalse()
    }

    @Test
    fun crossHostRedirectRechecksDestination() = runBlocking<Unit> {
        val lookup = HopLookup()
        val report = SiteVerdictEngine(lookup).verify("https://harmless-hop.example/go")
        assertThat(lookup.listedHosts).contains("known-drainer.example")
        assertThat(report.label).isEqualTo(SiteLabel.SCAM_BLOCKED)
    }

    @Test
    fun linkRiskHoldIsNotClobberedToClear() {
        val report = SiteReport(
            url = "http://example.com",
            finalUrl = "http://example.com",
            host = "example.com",
            label = SiteLabel.NO_RED_FLAGS,
            checks = emptyList(),
            chain = listOf("http://example.com"),
            why = "No red flags found",
        )
        val link = FoundLink("http://example.com", "example.com", "http://example.com", true, false, false, false, false, false)
        val repo = ShieldRepository::class.java
        assertThat(repo.methods.any { it.name == "siteScanResult" }).isTrue()
        val result = LinkRisk.apply(
            ScanResult(ScanKind.LINK, report.finalUrl, report.gate(), report.headline(), "CLEAN", "why", "next", emptyList()),
            link,
            null,
        )
        assertThat(result.gate).isEqualTo(GateVerdict.HOLD)
    }

    @Test
    fun canonicalNumbersMatchJavascript() {
        assertThat(ReceiptCanonical.jsonNumber(0.00001772)).isEqualTo("0.00001772")
        assertThat(ReceiptCanonical.jsonNumber(0.0001)).isEqualTo("0.0001")
        assertThat(ReceiptCanonical.jsonNumber(1e-7)).isEqualTo("1e-7")
        assertThat(ReceiptCanonical.jsonNumber(1e21)).isEqualTo("1e+21")
        assertThat(ReceiptCanonical.jsonNumber(10000000.5)).isEqualTo("10000000.5")
    }

    @Test
    fun countryCodesDoNotCollideAndAreaCode252IsNotAScamPrefix() {
        assertThat(CallRules.numbersMatch("+447542369166", "(754) 236-9166")).isFalse()
        assertThat(CallRules.numbersMatch("+917542369166", "754-236-9166")).isFalse()
        assertThat(CallRules.numbersMatch("+17542369166", "7542369166")).isTrue()
        val decision = CallRules.decide(
            number = "2525550142",
            verificationStatus = null,
            sdkInt = 34,
            userBlocklist = emptyList(),
            userAllowlist = emptyList(),
            contacts = listOf("2525550142"),
        )
        assertThat(decision.headline).isEqualTo("Trusted")
    }

    @Test
    fun unknownCallerReceiptIsARealCall() {
        assertThat(CallJunkFilter.isNotACall(VoipCallParser.UNKNOWN_CALLER)).isFalse()
    }

    @Test
    fun conversationCacheDoesNotNameTheCaller() {
        val facts = VoipNotificationFacts(
            packageName = "org.telegram.messenger",
            title = "Telegram",
            text = "Incoming call",
            conversationName = "Mom",
        )
        assertThat(VoipCallParser.resolveCaller(facts, "Telegram")).isNotEqualTo("Mom")
    }

    @Test
    fun solanaPayHttpsQrIsKept() {
        assertThat(ScanCapture.fromQr("solana:https://drainer.example/pay")).isEqualTo("https://drainer.example/pay")
    }

    private class HopLookup : SiteLookup {
        val listedHosts = mutableListOf<String>()
        override suspend fun redirects(url: String) = RedirectAnswer(
            listOf(url, "https://known-drainer.example/claim"),
            "https://known-drainer.example/claim",
            false,
            "hop",
        )
        override suspend fun dns(host: String) = DnsAnswer(true, false, "DNS ok")
        override suspend fun rdap(host: String) = RdapAnswer(800, "2024-01-01T00:00:00Z", false, "Domain 2 yrs old")
        override suspend fun tls(host: String) = TlsAnswer("CN=test", "2024-01-01", false, "cert OK", certAgeDays = 40, firstSeenDays = 40)
        override suspend fun lists(host: String): ListAnswer {
            listedHosts += host
            return if (host == "known-drainer.example") ListAnswer("known-drainer.example", true, "listed")
            else ListAnswer(null, true, "no list hit")
        }
        override suspend fun safeBrowsing(url: String, apiKey: String?) =
            SafeBrowsingAnswer(false, "Safe Browsing not configured", skipped = true)
        override suspend fun page(url: String) = PageAnswer("", "", false, "page skipped", skipped = true)
        override fun feedsReady() = true
        override fun listVersion() = "test"
    }
}
