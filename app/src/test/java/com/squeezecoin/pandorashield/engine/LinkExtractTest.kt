package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import com.squeezecoin.pandorashield.notify.NotificationScanText
import org.junit.Test

class LinkExtractTest {
    private val engine = PandoraEngine(blocklist = { listOf("phish.test") }, allowlist = { emptyList() })

    @Test
    fun telegramBareDomainIsOneHttpsLink() {
        val text = NotificationScanText.collect(
            title = "Squeeze Coin",
            text = "Squeezecoinhq.com ",
            messagingTexts = listOf("Squeezecoinhq.com ", "Check it out"),
        )
        val links = Extractor.links(text)
        assertThat(links).hasSize(1)
        assertThat(links.single().url).isEqualTo("https://squeezecoinhq.com")
        assertThat(links.single().host).isEqualTo("squeezecoinhq.com")
    }

    @Test
    fun bareApexAndPathDomainsAreExtracted() {
        assertThat(Extractor.links("example.xyz").single().url).isEqualTo("https://example.xyz")
        assertThat(Extractor.links("claim.example.io/verify").single().url).isEqualTo("https://claim.example.io/verify")
        assertThat(Extractor.links("squeezecoinhq.com/claim").single().url).isEqualTo("https://squeezecoinhq.com/claim")
        assertThat(Extractor.links("drain-claim.xyz").single().url).isEqualTo("https://drain-claim.xyz")
    }

    @Test
    fun trailingPunctuationDoesNotDropTheDomain() {
        listOf(
            "example.xyz).",
            "example.xyz,",
            "example.xyz.",
            "(example.xyz)",
            "\"example.xyz\"",
            "'example.xyz'",
            "[example.xyz]",
        ).forEach { sample ->
            assertThat(Extractor.links(sample).single().host).isEqualTo("example.xyz")
        }
    }

    @Test
    fun httpIsWarnAndHttpsIsNotATrustSignal() {
        val http = Extractor.links("http://example.com/login").single()
        val https = Extractor.links("https://example.com/login").single()
        val httpScan = LinkRisk.apply(engine.scanDomain(http.host, ScanKind.LINK), http, "Squeeze Coin")
        val httpsScan = LinkRisk.apply(engine.scanDomain(https.host, ScanKind.LINK), https, "Squeeze Coin")
        val blocked = Extractor.links("https://phish.test/login").single()
        val blockedScan = LinkRisk.apply(engine.scanDomain(blocked.host, ScanKind.LINK), blocked, "Squeeze Coin")
        assertThat(http.http).isTrue()
        assertThat(httpScan.gate).isEqualTo(GateVerdict.HOLD)
        assertThat(httpScan.reason).contains("not secure http")
        assertThat(https.http).isFalse()
        assertThat(httpsScan.gate).isNotEqualTo(GateVerdict.PASS)
        assertThat(blockedScan.gate).isEqualTo(GateVerdict.BLOCK)
        assertThat(LinkRisk.label(blockedScan.gate)).isEqualTo("Block")
    }

    @Test
    fun punycodeAndHomographsAreWarn() {
        val puny = Extractor.links("https://xn--pple-43d.com").single()
        val homo = Extractor.links("https://g\u043Eogle.com").single()
        assertThat(puny.punycode).isTrue()
        assertThat(LinkRisk.apply(engine.scanDomain(puny.host, ScanKind.LINK), puny, null).gate).isNotEqualTo(GateVerdict.PASS)
        assertThat(LinkRisk.apply(engine.scanDomain(puny.host, ScanKind.LINK), puny, null).reason).contains("punycode")
        assertThat(homo.lookalike).isTrue()
        assertThat(homo.host).isNotEqualTo("google.com")
        assertThat(homo.punycode || homo.host.contains("xn--")).isTrue()
        val homoScan = LinkRisk.apply(engine.scanDomain(homo.host, ScanKind.LINK), homo, null)
        assertThat(homoScan.gate).isNotEqualTo(GateVerdict.PASS)
        assertThat(homoScan.gate).isNotEqualTo(GateVerdict.CLEAR)
        assertThat(homoScan.reason).contains("lookalike characters")
    }

    @Test
    fun obfuscatedFormsNormalizeAndWarn() {
        val samples = listOf(
            "hxxps://example.com/claim",
            "hxxp://example.com/claim",
            "example[.]com",
            "example(.)com",
            "example dot com",
            "example . com",
            "exam\u200Bple.com",
        )
        samples.forEach { sample ->
            val link = Extractor.links(sample).single()
            assertThat(link.host).isEqualTo("example.com")
            assertThat(link.obfuscated).isTrue()
            val scan = LinkRisk.apply(engine.scanDomain(link.host, ScanKind.LINK), link, null)
            assertThat(scan.gate).isEqualTo(GateVerdict.HOLD)
        }
    }

    @Test
    fun shortenersAreFlaggedBeforeAnyNetworkCall() {
        listOf("t.me/squeezecoin", "bit.ly/x", "tinyurl.com/abc", "goo.gl/xyz").forEach { sample ->
            val link = Extractor.links(sample).single()
            assertThat(link.shortener).isTrue()
            val scan = LinkRisk.apply(engine.scanDomain(link.host, ScanKind.LINK), link, null)
            assertThat(scan.gate).isNotEqualTo(GateVerdict.HOLD)
            assertThat(scan.reason).contains("shortened link, destination hidden")
        }
    }

    @Test
    fun ipLinksAreExtractedAndWarned() {
        val link = Extractor.links("http://192.0.2.10/login").single()
        assertThat(link.ip).isTrue()
        val scan = LinkRisk.apply(engine.scanDomain(link.host, ScanKind.LINK), link, null)
        assertThat(scan.gate).isEqualTo(GateVerdict.HOLD)
        assertThat(scan.reason).contains("raw IP address")
    }

    @Test
    fun versionsFilesEmailsMintsPricesAndTimesAreNotLinks() {
        val samples = listOf(
            "v4.0.1",
            "1.2.3",
            "AmSLebuF5rPu1GeWswy9TV5baQtQzKVsGGrK5raEbunt",
            "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v",
            "AppDatabase.db",
            "photo.jpg",
            "build.gradle.kts",
            "user@domain.com",
            "3.50",
            "14.41",
            "e.g.",
        )
        samples.forEach { sample ->
            assertThat(Extractor.links(sample)).isEmpty()
        }
        listOf(
            "connect the dot com boom",
            "dot the i",
            "polka dot dress",
            "I'll be there at 5 dot 30",
        ).forEach { prose ->
            assertThat(Extractor.links(prose)).isEmpty()
        }
        assertThat(Extractor.links("site dot com").single().host).isEqualTo("site.com")
        assertThat(Extractor.links("Squeezecoinhq.com").single().host).isEqualTo("squeezecoinhq.com")
        assertThat(Extractor.links("drain-claim.xyz").single().host).isEqualTo("drain-claim.xyz")
        assertThat(Extractor.solanaAddresses("CA AmSLebuF5rPu1GeWswy9TV5baQtQzKVsGGrK5raEbunt")).contains(
            "AmSLebuF5rPu1GeWswy9TV5baQtQzKVsGGrK5raEbunt",
        )
    }
}
