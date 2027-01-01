package com.squeezecoin.pandorashield.engine

/** Free Jupiter price, no API key. */
class JupiterPriceClient {
    suspend fun priceUsd(mint: String): Double? {
        val v3 = HttpJson.get("https://lite-api.jup.ag/price/v3?ids=$mint")
        v3.json?.optJSONObject(mint)?.optDouble("usdPrice")?.takeIf { !it.isNaN() && it > 0 }?.let { return it }
        val v2 = HttpJson.get("https://api.jup.ag/price/v2?ids=$mint")
        val row = v2.json?.optJSONObject("data")?.optJSONObject(mint)
        return row?.optString("price")?.toDoubleOrNull()?.takeIf { it > 0 }
    }
}
