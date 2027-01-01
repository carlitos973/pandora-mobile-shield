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
    val volumeH24Usd: Double? = null,
    val firstPoolAgeHours: Double? = null,
    val poolCount: Int? = null,
)

class DexScreenerClient(
    private val baseUrl: String = "https://api.dexscreener.com/latest/dex/tokens",
) {
    suspend fun fetch(mint: String): DexSnapshot {
        val res = HttpJson.get("$baseUrl/$mint")
        if (!res.ok || res.json == null) return DexSnapshot(false, res.error ?: "DexScreener unavailable")
        val pairs = res.json.optJSONArray("pairs") ?: return DexSnapshot(false, "DexScreener returned no pairs")
        var liq = 0.0
        var vol = 0.0
        var sawLiq = false
        var oldestMs: Long? = null
        var price: Double? = null
        var fdv: Double? = null
        var mcap: Double? = null
        var name: String? = null
        var symbol: String? = null
        var image: String? = null
        var count = 0
        for (i in 0 until pairs.length()) {
            val p = pairs.optJSONObject(i) ?: continue
            if (!p.optString("chainId").equals("solana", true)) continue
            val base = p.optJSONObject("baseToken")
            if (base?.optString("address") != mint && p.optJSONObject("quoteToken")?.optString("address") != mint) continue
            count++
            p.optJSONObject("liquidity")?.optDouble("usd")?.takeIf { !it.isNaN() }?.let {
                liq += it
                sawLiq = true
            }
            p.optJSONObject("volume")?.optDouble("h24")?.takeIf { !it.isNaN() }?.let { vol += it }
            val created = p.optLong("pairCreatedAt").takeIf { it > 0 }
            if (created != null) oldestMs = if (oldestMs == null) created else minOf(oldestMs, created)
            if (price == null) price = p.optString("priceUsd").toDoubleOrNull()
            if (fdv == null) fdv = p.optDouble("fdv").takeIf { !it.isNaN() && p.has("fdv") }
            if (mcap == null) mcap = p.optDouble("marketCap").takeIf { !it.isNaN() && p.has("marketCap") }
            if (name == null) name = base?.optString("name")
            if (symbol == null) symbol = base?.optString("symbol")
            if (image == null) image = p.optJSONObject("info")?.optString("imageUrl")?.takeIf { it.isNotBlank() }
        }
        if (count == 0) return DexSnapshot(false, "DexScreener has no Solana pairs for this mint")
        val ageH = oldestMs?.let { (System.currentTimeMillis() - it) / 3_600_000.0 }
        return DexSnapshot(
            ok = true,
            name = name,
            symbol = symbol,
            imageUrl = image,
            priceUsd = price,
            fdvUsd = fdv,
            marketCapUsd = mcap,
            liquidityUsd = if (sawLiq) liq else null,
            volumeH24Usd = vol.takeIf { it > 0 || sawLiq },
            firstPoolAgeHours = ageH,
            poolCount = count,
        )
    }
}
