package com.squeezecoin.pandorashield.engine

import org.json.JSONObject
import java.time.Instant
import java.time.OffsetDateTime

data class GeckoSnapshot(
    val ok: Boolean,
    val error: String? = null,
    val name: String? = null,
    val symbol: String? = null,
    val imageUrl: String? = null,
    val priceUsd: Double? = null,
    val fdvUsd: Double? = null,
    val marketCapUsd: Double? = null,
    val liquidityUsd: Double? = null,
    val mainPoolLiquidityUsd: Double? = null,
    val bondingCurveUsd: Double? = null,
    val volumeH24Usd: Double? = null,
    val firstPoolAgeHours: Double? = null,
    val poolCount: Int? = null,
    val totalPoolCount: Int? = null,
    val pools: List<PoolView> = emptyList(),
    val holdersCount: Int? = null,
    val top10Pct: Double? = null,
    val mintAuthority: String? = null,
    val freezeAuthority: String? = null,
    val isHoneypot: String? = null,
    val developerHoldingPct: Double? = null,
)

class GeckoTerminalClient(
    private val baseUrl: String = "https://api.geckoterminal.com/api/v2",
) {
    suspend fun fetch(mint: String): GeckoSnapshot {
        FeedBackoff.cached(mint)?.let { return it }
        if (FeedBackoff.rateLimited(mint)) {
            return GeckoSnapshot(false, "HTTP 429 from GeckoTerminal")
        }
        val token = HttpJson.get("$baseUrl/networks/solana/tokens/$mint", retries = 1)
        val info = HttpJson.get("$baseUrl/networks/solana/tokens/$mint/info", retries = 1)
        val pools = HttpJson.get("$baseUrl/networks/solana/tokens/$mint/pools", retries = 1)
        if (!token.ok && !info.ok && !pools.ok) {
            val failed = GeckoSnapshot(false, listOfNotNull(token.error, info.error, pools.error).joinToString("; "))
            FeedBackoff.remember(mint, failed)
            return failed
        }
        val ta = token.json?.optJSONObject("data")?.optJSONObject("attributes")
        val ia = info.json?.optJSONObject("data")?.optJSONObject("attributes")
        val poolArr = pools.json?.optJSONArray("data")
        val parsedPools = mutableListOf<PoolView>()
        var oldest: Double? = null
        if (poolArr != null) {
            val now = Instant.now().epochSecond
            for (i in 0 until poolArr.length()) {
                val item = poolArr.optJSONObject(i) ?: continue
                val attrs = item.optJSONObject("attributes") ?: continue
                val dex = item.optJSONObject("relationships")?.optJSONObject("dex")?.optJSONObject("data")?.optString("id").orEmpty()
                val quoteId = item.optJSONObject("relationships")?.optJSONObject("quote_token")?.optJSONObject("data")?.optString("id").orEmpty()
                val quoteMint = quoteId.removePrefix("solana_")
                val name = attrs.optString("name")
                val h24 = attrs.optJSONObject("transactions")?.optJSONObject("h24")
                val trades = if (h24 != null) h24.optInt("buys") + h24.optInt("sells") else null
                parsedPools += PoolView(
                    dex = dex,
                    name = name,
                    quoteSymbol = LiquidityMath.quoteSymbolFromName(name),
                    quoteMint = quoteMint.ifBlank { null },
                    reserveUsd = attrs.optString("reserve_in_usd").toDoubleOrNull(),
                    quoteLiquidityUsd = attrs.optString("quote_token_liquidity_usd").toDoubleOrNull(),
                    dexLiquidityUsd = null,
                    address = attrs.optString("address").ifBlank { null },
                    tradesH24 = trades,
                )
                val ts = parseTime(attrs.optString("pool_created_at")) ?: continue
                val ageH = (now - ts) / 3600.0
                oldest = if (oldest == null) ageH else maxOf(oldest, ageH)
            }
        }
        val liq = LiquidityMath.fromGecko(parsedPools)
        val holders = ia?.optJSONObject("holders")
        val top10 = holders?.optJSONObject("distribution_percentage")?.optString("top_10")?.toDoubleOrNull()
        val errors = listOfNotNull(
            if (!token.ok) "token: ${token.error}" else null,
            if (!info.ok) "info: ${info.error}" else null,
            if (!pools.ok) "pools: ${pools.error}" else null,
        )
        val snapshot = GeckoSnapshot(
            ok = ta != null || ia != null || parsedPools.isNotEmpty(),
            error = errors.takeIf { it.isNotEmpty() }?.joinToString("; "),
            name = text(ta, "name") ?: text(ia, "name"),
            symbol = text(ta, "symbol") ?: text(ia, "symbol"),
            imageUrl = text(ta, "image_url") ?: text(ia, "image_url"),
            priceUsd = ta?.optString("price_usd")?.toDoubleOrNull(),
            fdvUsd = ta?.optString("fdv_usd")?.toDoubleOrNull(),
            marketCapUsd = ta?.optString("market_cap_usd")?.toDoubleOrNull(),
            liquidityUsd = liq.tradableUsd,
            mainPoolLiquidityUsd = liq.mainPoolUsd,
            bondingCurveUsd = liq.bondingCurveUsd,
            volumeH24Usd = ta?.optJSONObject("volume_usd")?.optString("h24")?.toDoubleOrNull(),
            firstPoolAgeHours = oldest,
            poolCount = liq.activePools.takeIf { parsedPools.isNotEmpty() },
            totalPoolCount = parsedPools.size.takeIf { it > 0 },
            pools = parsedPools,
            holdersCount = holders?.optInt("count")?.takeIf { holders.has("count") },
            top10Pct = top10,
            mintAuthority = text(ia, "mint_authority"),
            freezeAuthority = text(ia, "freeze_authority"),
            isHoneypot = text(ia, "is_honeypot"),
            developerHoldingPct = ia?.optString("developer_holding_percentage")?.toDoubleOrNull(),
        )
        FeedBackoff.remember(mint, snapshot)
        return snapshot
    }

    private fun text(obj: JSONObject?, key: String): String? {
        if (obj == null || !obj.has(key) || obj.isNull(key)) return null
        return obj.optString(key).takeIf { it.isNotBlank() && it != "null" }
    }

    private fun parseTime(s: String?): Long? {
        if (s.isNullOrBlank()) return null
        return try {
            Instant.parse(s).epochSecond
        } catch (_: Exception) {
            try {
                OffsetDateTime.parse(s).toEpochSecond()
            } catch (_: Exception) {
                null
            }
        }
    }
}
