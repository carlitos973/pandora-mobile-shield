package com.squeezecoin.pandorashield.engine

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * CoinGecko Onchain Pro client. Paid. Never constructed unless settings enable it
 * and a key is present. The key is never logged.
 */
class CoinGeckoProClient(
    private val apiKey: String,
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build(),
    private val baseUrl: String = "https://pro-api.coingecko.com/api/v3",
) : TokenVitalsClient {
    override val name = "coingecko-pro"
    override val paid = true

    override suspend fun fetch(mint: String): TokenVitals {
        if (apiKey.isBlank()) {
            return TokenVitals(mint, source = name, gaps = listOf("CoinGecko API key is not set."))
        }
        val token = get("/onchain/networks/solana/tokens/$mint?include=top_pools")
        val info = get("/onchain/networks/solana/tokens/$mint/info")
        val pools = get("/onchain/networks/solana/tokens/$mint/pools")
        val gaps = mutableListOf<String>()
        if (token == null) gaps += "CoinGecko token endpoint failed."
        if (info == null) gaps += "CoinGecko info endpoint failed."
        val ta = token?.optJSONObject("data")?.optJSONObject("attributes")
        val ia = info?.optJSONObject("data")?.optJSONObject("attributes")
        val holders = ia?.optJSONObject("holders")
        var oldest: Double? = null
        val poolData = pools?.optJSONArray("data")
        if (poolData != null) {
            val now = System.currentTimeMillis() / 1000.0
            for (i in 0 until poolData.length()) {
                val created = poolData.optJSONObject(i)?.optJSONObject("attributes")?.optString("pool_created_at")
                val ts = created?.let { runCatching { java.time.Instant.parse(it).epochSecond.toDouble() }.getOrNull() }
                if (ts != null) {
                    val age = (now - ts) / 3600.0
                    oldest = if (oldest == null) age else maxOf(oldest, age)
                }
            }
        }
        return TokenVitals(
            mint = mint,
            name = ta?.optString("name"),
            symbol = ta?.optString("symbol") ?: ia?.optString("symbol"),
            priceUsd = ta?.optString("price_usd")?.toDoubleOrNull(),
            fdvUsd = ta?.optString("fdv_usd")?.toDoubleOrNull(),
            liquidityUsd = ta?.optString("total_reserve_in_usd")?.toDoubleOrNull(),
            volumeH24Usd = ta?.optJSONObject("volume_usd")?.optString("h24")?.toDoubleOrNull(),
            firstPoolAgeHours = oldest,
            poolCount = poolData?.length(),
            holdersCount = holders?.optInt("count"),
            mintAuthority = ia?.optString("mint_authority"),
            freezeAuthority = ia?.optString("freeze_authority"),
            isHoneypot = ia?.optString("is_honeypot"),
            developerHoldingPct = ia?.optString("developer_holding_percentage")?.toDoubleOrNull(),
            source = name,
            gaps = gaps,
        )
    }

    private fun get(path: String): JSONObject? {
        return try {
            val req = Request.Builder()
                .url(baseUrl.trimEnd('/') + path)
                .header("Accept", "application/json")
                .header("x-cg-pro-api-key", apiKey)
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                JSONObject(resp.body?.string() ?: return null)
            }
        } catch (_: Exception) {
            null
        }
    }
}

/**
 * Pandora MCP engine. Each scan is a paid engine call. Off by default.
 */
class PandoraMcpClient(
    private val url: String,
    private val token: String,
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(150, TimeUnit.SECONDS)
        .build(),
) : PandoraEngineClient {
    override val name = "mcp"
    override val paid = true

    override suspend fun trace(query: String): EngineTrace {
        if (url.isBlank() || token.isBlank()) {
            return EngineTrace(false, name, "PANDORA_MCP_URL / token not set")
        }
        return try {
            val body = JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", 1)
                .put("method", "tools/call")
                .put(
                    "params",
                    JSONObject().put("name", "pandora_scan").put("arguments", JSONObject().put("query", query)),
                )
                .toString()
                .toRequestBody("application/json".toMediaType())
            val req = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $token")
                .post(body)
                .build()
            http.newCall(req).execute().use { resp ->
                val json = JSONObject(resp.body?.string() ?: "{}")
                val result = json.optJSONObject("result")?.optJSONObject("structuredContent")
                    ?: json.optJSONObject("result")
                    ?: return EngineTrace(false, name, "engine returned no result")
                val clusters = mutableListOf<String>()
                val arr = result.optJSONArray("clusters")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        clusters += arr.optJSONObject(i)?.optString("verdict").orEmpty()
                    }
                }
                val findings = mutableListOf<String>()
                val f = result.optJSONArray("findings")
                if (f != null) for (i in 0 until f.length()) findings += f.optString(i)
                EngineTrace(true, name, clusters = clusters.filter { it.isNotBlank() }, findings = findings)
            }
        } catch (e: Exception) {
            EngineTrace(false, name, "engine unreachable (${e.javaClass.simpleName})")
        }
    }
}
