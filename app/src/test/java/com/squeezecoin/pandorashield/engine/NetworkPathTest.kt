package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import com.squeezecoin.pandorashield.vpn.VpnShieldPlan
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Test

class NetworkPathTest {
    @Test
    fun geckoTerminalParsesMockServer() = runBlocking {
        FeedBackoff.clear()
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(TOKEN_JSON))
        server.enqueue(MockResponse().setBody(INFO_JSON))
        server.enqueue(MockResponse().setBody(POOLS_JSON))
        server.start()
        try {
            val snap = GeckoTerminalClient(server.url("/api/v2").toString().trimEnd('/')).fetch(MINT)
            assertThat(snap.ok).isTrue()
            assertThat(snap.symbol).isEqualTo("Squeeze")
            assertThat(snap.liquidityUsd).isEqualTo(750.0)
            assertThat(snap.poolCount).isEqualTo(2)
            assertThat(snap.totalPoolCount).isEqualTo(2)
            assertThat(snap.holdersCount).isEqualTo(1361)
            assertThat(snap.mintAuthority).isEqualTo("no")
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun dexScreenerParsesMockServer() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(DEX_JSON))
        server.start()
        try {
            val snap = DexScreenerClient(server.url("/latest/dex/tokens").toString().trimEnd('/')).fetch(MINT)
            assertThat(snap.ok).isTrue()
            assertThat(snap.liquidityUsd).isEqualTo(8736.9)
            assertThat(snap.poolCount).isEqualTo(1)
            assertThat(snap.priceUsd).isEqualTo(0.00001772)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun solanaRpcReadsMintAuthoritiesFromMock() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(MINT_JSON))
        server.start()
        try {
            val mint = SolanaRpcClient(listOf(server.url("/").toString().trimEnd('/'))).mintAccount(MINT)
            assertThat(mint.ok).isTrue()
            assertThat(mint.mintAuthority).isEqualTo("no")
            assertThat(mint.freezeAuthority).isEqualTo("no")
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun httpRetriesThenSucceeds() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(500).setBody("no"))
        server.enqueue(MockResponse().setBody("""{"ok":true}"""))
        server.start()
        try {
            val res = HttpJson.get(server.url("/x").toString(), retries = 3)
            assertThat(res.ok).isTrue()
            assertThat(server.requestCount).isEqualTo(2)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun vpnPlanExcludesOwnApplication() {
        val plan = VpnShieldPlan.forPackage("com.squeezecoin.pandorashield.debug")
        assertThat(plan.excludesOwnTraffic()).isTrue()
        assertThat(plan.routeDnsOnly).isTrue()
        assertThat(plan.mediaRouted).isFalse()
        assertThat(plan.disallowOwnPackage).isTrue()
    }

    @Test
    fun vitalsCacheReturnsLastResult() {
        val cache = VitalsCache(null)
        cache.put(TokenVitals(MINT, symbol = "Squeeze", liquidityUsd = 22000.0, source = "free-composite"))
        val hit = cache.get(MINT)
        assertThat(hit?.symbol).isEqualTo("Squeeze")
        assertThat(hit?.liquidityUsd).isEqualTo(22000.0)
    }

    companion object {
        const val MINT = "AmSLebuF5rPu1GeWswy9TV5baQtQzKVsGGrK5raEbunt"
        const val TOKEN_JSON = """{"data":{"attributes":{"name":"Squeeze Coin","symbol":"Squeeze","price_usd":"0.0000177","fdv_usd":"16149","market_cap_usd":null,"total_reserve_in_usd":"22840","volume_usd":{"h24":"61"},"image_url":"https://example.com/logo.png"}}}"""
        const val INFO_JSON = """{"data":{"attributes":{"name":"Squeeze Coin","symbol":"Squeeze","mint_authority":"no","freeze_authority":"no","holders":{"count":1361,"distribution_percentage":{"top_10":"52.6"}}}}}"""
        const val POOLS_JSON = """{"data":[{"attributes":{"name":"Squeeze / SOL","reserve_in_usd":"1000","pool_created_at":"2025-07-29T00:42:53Z"},"relationships":{"dex":{"data":{"id":"meteora-damm-v2"}},"quote_token":{"data":{"id":"solana_So11111111111111111111111111111111111111112"}}}},{"attributes":{"name":"Squeeze / USDC","reserve_in_usd":"500","pool_created_at":"2025-08-01T00:00:00Z"},"relationships":{"dex":{"data":{"id":"meteora-damm-v2"}},"quote_token":{"data":{"id":"solana_EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"}}}}]}"""
        const val DEX_JSON = """{"pairs":[{"chainId":"solana","dexId":"meteora","priceUsd":"0.00001772","fdv":16172,"marketCap":16172,"pairCreatedAt":1753752801000,"liquidity":{"usd":8736.9},"volume":{"h24":56.36},"baseToken":{"address":"$MINT","name":"Squeeze Coin","symbol":"Squeeze"},"quoteToken":{"address":"So11111111111111111111111111111111111111112","symbol":"SOL"}}]}"""
        const val MINT_JSON = """{"jsonrpc":"2.0","result":{"value":{"data":{"parsed":{"info":{"mintAuthority":null,"freezeAuthority":null,"supply":"100","decimals":6}}}}}}"""
    }
}
