package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

class LiveGenesisAndTimingTest {
    @Test
    fun bundledGenesisSignaturesMatchArchivalRpc() = runBlocking {
        val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneOffset.UTC)
        KnownGenesis.entries.forEach { entry ->
            val tx = rpc(
                "getTransaction",
                JSONArray().put(entry.signature).put(
                    JSONObject().put("encoding", "json").put("maxSupportedTransactionVersion", 0),
                ),
            )
            assumeTrue("archival RPC unavailable for ${entry.symbol}", tx != null)
            val blockTime = tx!!.optJSONObject("result")?.optLong("blockTime") ?: 0L
            assertThat(blockTime).isEqualTo(entry.blockTimeSec)
            assertThat(fmt.format(Instant.ofEpochSecond(blockTime))).isEqualTo(entry.launchDate)
            val account = SolanaPda.metadata(entry.mint) ?: entry.mint
            val older = rpc(
                "getSignaturesForAddress",
                JSONArray().put(account).put(JSONObject().put("limit", 1).put("before", entry.signature)),
            )
            assumeTrue("archival signature page unavailable for ${entry.symbol}", older != null)
            val arr = older!!.optJSONArray("result") ?: JSONArray()
            assertThat(older.has("result")).isTrue()
            assertThat(arr.length()).isEqualTo(0)
        }
    }

    @Test
    fun deviceConcurrencyFirstRenderForMajorMintsIsUnderFifteenSeconds() = runBlocking {
        System.setProperty("pandora.rpc.concurrency", "2")
        println("TIMING concurrency=2")
        firstRenderForMajorMintsIsUnderFifteenSeconds()
        System.clearProperty("pandora.rpc.concurrency")
        Unit
    }

    @Test
    fun firstRenderForMajorMintsIsUnderFifteenSeconds() = runBlocking {
        if (System.getProperty("pandora.rpc.concurrency") == null) {
            System.setProperty("pandora.rpc.concurrency", "3")
        }
        val cases = listOf(
            "SQUEEZE" to "AmSLebuF5rPu1GeWswy9TV5baQtQzKVsGGrK5raEbunt",
            "BONK" to "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263",
            "JUP" to "JUPyiwrYJFskUPiHa7hkeR8VUtAeFoSYbKedZNsDvCN",
            "WIF" to "EKpQGSJtjMFqKZ9KQanSqYXRcF8fBopzLHYxdM65zcjm",
            "USDC" to "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v",
        )
        val client = CompositeVitalsClient()
        val lines = mutableListOf<String>()
        for ((symbol, mint) in cases) {
            var firstMs: Long? = null
            val started = System.currentTimeMillis()
            val finalVitals = client.fetchProgressive(mint) { vitals ->
                if (firstMs == null) firstMs = System.currentTimeMillis() - started
                if (vitals.priceUsd == null && vitals.liquidityUsd == null && vitals.mintAuthority == null) {
                    // keep going; a total miss is handled after the call
                }
            }
            val totalMs = System.currentTimeMillis() - started
            assumeTrue("network unavailable for $symbol", finalVitals.priceUsd != null || finalVitals.mintAuthority != null)
            val first = firstMs ?: totalMs
            lines += "$symbol first=${first}ms total=${totalMs}ms launch=${finalVitals.launchDate} liq=${finalVitals.liquidityUsd}"
            println("TIMING $symbol first=${first}ms total=${totalMs}ms launch=${finalVitals.launchDate}")
            assertThat(first).isLessThan(15_000L)
        }
        println(lines.joinToString("\n"))
    }

    private suspend fun rpc(method: String, params: JSONArray): JSONObject? {
        val payload = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", 1)
            .put("method", method)
            .put("params", params)
            .toString()
        val body = HttpJson.post("https://api.mainnet-beta.solana.com", payload, retries = 2)
        if (!body.ok) return null
        return body.json
    }
}
