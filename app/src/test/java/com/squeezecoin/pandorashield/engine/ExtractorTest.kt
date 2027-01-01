package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ExtractorTest {
    @Test
    fun extractsHttpsAndBareDomains() {
        val text = "claim at https://squeeze.airdrop15.click/now and also www.phantom.app/foo plus sowallet.app"
        val urls = Extractor.urls(text)
        assertThat(urls.any { it.contains("squeeze.airdrop15.click") }).isTrue()
        assertThat(Extractor.domains(text)).contains("squeeze.airdrop15.click")
        assertThat(Extractor.domains(text)).contains("phantom.app")
        assertThat(Extractor.domains(text)).contains("sowallet.app")
    }

    @Test
    fun extractsSolanaMintAndWallet() {
        val mint = "AmSLebuF5rPu1GeWswy9TV5baQtQzKVsGGrK5raEbunt"
        val text = "CA $mint do not share seed"
        assertThat(Extractor.solanaAddresses(text)).contains(mint)
        assertThat(Extractor.isSolanaAddress(mint)).isTrue()
        assertThat(Extractor.isSolanaAddress("not-an-address")).isFalse()
        assertThat(Extractor.isSolanaAddress("0x2EeC3a8D5f9Dfc53b7B350182d824606a42D3339")).isFalse()
    }

    @Test
    fun extractsEvmAddress() {
        val items = Extractor.extract("send to 0x2EeC3a8D5f9Dfc53b7B350182d824606a42D3339 please")
        assertThat(items.any { it.kind == ItemKind.EVM_ADDRESS }).isTrue()
    }

    @Test
    fun stripsTrailingPunctuationFromUrls() {
        val urls = Extractor.urls("see https://claim-yj.netlify.app).")
        assertThat(urls.single()).isEqualTo("https://claim-yj.netlify.app")
    }

    @Test
    fun hostOfHandlesPortsAndUserinfo() {
        assertThat(Extractor.hostOf("https://user@evil.example:8443/path")).isEqualTo("evil.example")
        assertThat(Extractor.normalizeHost("WWW.Example.COM.")).isEqualTo("example.com")
    }
}
