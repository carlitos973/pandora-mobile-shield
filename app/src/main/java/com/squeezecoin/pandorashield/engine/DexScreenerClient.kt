package com.squeezecoin.pandorashield.engine

data class DexSnapshot(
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
    val mainPairVolumeH24Usd: Double? = null,
    val firstPoolAgeHours: Double? = null,
    val poolCount: Int? = null,
    val totalPoolCount: Int? = null,
    val pools: List<PoolView> = emptyList(),
)

class DexScreenerClient(
    private val baseUrl: String = "https://api.dexscreener.com/latest/dex/tokens",
) {
    suspend fun fetch(mint: String): DexSnapshot {
        val res = HttpJson.get("$baseUrl/$mint")
        if (!res.ok || res.json == null) return DexSnapshot(false, res.error ?: "DexScreener unavailable")
        val pairs = res.json.optJSONArray("pairs") ?: return DexSnapshot(false, "DexScreener returned no pairs")
        var vol = 0.0
        var mainPairVol: Double? = null
        var mainPairLiq = -1.0
        var oldestMs: Long? = null
        var price: Double? = null
        var fdv: Double? = null
        var mcap: Double? = null
        var name: String? = null
        var symbol: String? = null
        var image: String? = null
        val parsed = mutableListOf<PoolView>()
        for (i in 0 until pairs.length()) {
            val p = pairs.optJSONObject(i) ?: continue
            if (!p.optString("chainId").equals("solana", true)) continue
            val base = p.optJSONObject("baseToken")
            val quote = p.optJSONObject("quoteToken")
            val tokenIsBase = base?.optString("address") == mint
            val tokenIsQuote = quote?.optString("address") == mint
            if (!tokenIsBase && !tokenIsQuote) continue
            val other = if (tokenIsBase) quote else base
            val liqUsd = p.optJSONObject("liquidity")?.optDouble("usd")?.takeIf { !it.isNaN() }
            parsed += PoolView(
                dex = p.optString("dexId"),
                name = "${base?.optString("symbol")} / ${quote?.optString("symbol")}",
                quoteSymbol = other?.optString("symbol"),
                quoteMint = other?.optString("address"),
                reserveUsd = liqUsd,
                quoteLiquidityUsd = null,
                dexLiquidityUsd = liqUsd,
                address = p.optString("pairAddress").ifBlank { null },
                tradesH24 = p.optJSONObject("txns")?.optJSONObject("h24")?.let { it.optInt("buys") + it.optInt("sells") },
            )
            val pairVol = p.optJSONObject("volume")?.optDouble("h24")?.takeIf { !it.isNaN() }
            pairVol?.let { vol += it }
            if (pairVol != null && (liqUsd ?: 0.0) >= mainPairLiq) {
                mainPairLiq = liqUsd ?: 0.0
                mainPairVol = pairVol
            }
            val created = p.optLong("pairCreatedAt").takeIf { it > 0 }
            if (created != null) oldestMs = if (oldestMs == null) created else minOf(oldestMs, created)
            if (price == null) price = p.optString("priceUsd").toDoubleOrNull()
            if (fdv == null) fdv = p.optDouble("fdv").takeIf { !it.isNaN() && p.has("fdv") }
            if (mcap == null) mcap = p.optDouble("marketCap").takeIf { !it.isNaN() && p.has("marketCap") }
            val token = if (tokenIsBase) base else quote
            if (name == null) name = token?.optString("name")
            if (symbol == null) symbol = token?.optString("symbol")
            if (image == null) image = p.optJSONObject("info")?.optString("imageUrl")?.takeIf { it.isNotBlank() }
        }
        if (parsed.isEmpty()) return DexSnapshot(false, "DexScreener has no Solana pairs for this mint")
        val liq = LiquidityMath.fromDex(parsed)
        val ageH = oldestMs?.let { (System.currentTimeMillis() - it) / 3_600_000.0 }
        return DexSnapshot(
            ok = true,
            name = name,
            symbol = symbol,
            imageUrl = image,
            priceUsd = price,
            fdvUsd = fdv,
            marketCapUsd = mcap,
            liquidityUsd = liq.tradableUsd,
            mainPoolLiquidityUsd = liq.mainPoolUsd,
            bondingCurveUsd = liq.bondingCurveUsd,
            volumeH24Usd = vol.takeIf { it > 0 },
            mainPairVolumeH24Usd = mainPairVol?.takeIf { it > 0 },
            firstPoolAgeHours = ageH,
            poolCount = liq.activePools,
            totalPoolCount = liq.totalPools,
            pools = parsed,
        )
    }
}
