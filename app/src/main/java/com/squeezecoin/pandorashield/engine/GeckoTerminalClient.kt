package com.squeezecoin.pandorashield.engine

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.time.Instant
import java.util.concurrent.TimeUnit

/**
 * Free, keyless GeckoTerminal public API. Used only when the owner leaves
 * "free on-chain vitals" enabled. Failures become data gaps, never a crash.
 */
class GeckoTerminalClient(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build(),
    private val baseUrl: String = "https://api.geckoterminal.com/api/v2",
) : TokenVitalsClient {
    override val name = "geckoterminal"
    override val paid = false

    override suspend fun fetch(mint: String): TokenVitals {
        if (!Extractor.isSolanaAddress(mint)) {
            return TokenVitals(mint, source = name, gaps = listOf("Not a Solana address."))
        }
        val gaps = mutableListOf<String>()
        val token = getJson("$baseUrl/networks/solana/tokens/$mint")
        val info = getJson("$baseUrl/networks/solana/tokens/$mint/info")
        val pools = getJson("$baseUrl/networks/solana/tokens/$mint/pools")
        if (token == null) gaps += "GeckoTerminal token endpoint unavailable."
        if (info == null) gaps += "GeckoTerminal info endpoint unavailable."
        if (pools == null) gaps += "GeckoTerminal pools endpoint unavailable."

        val ta = token?.optJSONObject("data")?.optJSONObject("attributes")
        val ia = info?.optJSONObject("data")?.optJSONObject("attributes")
        val poolArr = pools?.optJSONArray("data")
        var oldest: Double? = null
        var poolCount = 0
        if (poolArr != null) {
            poolCount = poolArr.length()
            val now = Instant.now().epochSecond
            for (i in 0 until poolArr.length()) {
                val created = poolArr.optJSONObject(i)?.optJSONObject("attributes")?.optString("pool_created_at")
                val ts = parseTime(created) ?: continue
                val ageH = (now - ts) / 3600.0
                oldest = if (oldest == null) ageH else maxOf(oldest, ageH)
            }
        }
        val holders = ia?.optJSONObject("holders")
        return TokenVitals(
            mint = mint,
            name = ta?.optString("name")?.ifBlank { ia?.optString("name") },
            symbol = ta?.optString("symbol")?.ifBlank { ia?.optString("symbol") },
            priceUsd = ta?.optString("price_usd")?.toDoubleOrNull(),
            fdvUsd = ta?.optString("fdv_usd")?.toDoubleOrNull(),
            liquidityUsd = ta?.optString("total_reserve_in_usd")?.toDoubleOrNull(),
            volumeH24Usd = ta?.optJSONObject("volume_usd")?.optString("h24")?.toDoubleOrNull(),
            firstPoolAgeHours = oldest,
            poolCount = if (poolCount == 0) null else poolCount,
            holdersCount = holders?.optInt("count")?.takeIf { holders.has("count") },
            mintAuthority = ia?.optString("mint_authority")?.ifBlank { null },
            freezeAuthority = ia?.optString("freeze_authority")?.ifBlank { null },
            isHoneypot = ia?.optString("is_honeypot")?.ifBlank { null },
            developerHoldingPct = ia?.optString("developer_holding_percentage")?.toDoubleOrNull(),
            source = name,
            gaps = gaps,
        )
    }

    private fun getJson(url: String): JSONObject? {
        return try {
            val req = Request.Builder().url(url).header("Accept", "application/json").build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string() ?: return null
                JSONObject(body)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun parseTime(s: String?): Long? {
        if (s.isNullOrBlank()) return null
        return try {
            Instant.parse(s.replace("Z", "Z")).epochSecond
        } catch (_: Exception) {
            try {
                Instant.parse(s).epochSecond
            } catch (_: Exception) {
                null
            }
        }
    }
}
