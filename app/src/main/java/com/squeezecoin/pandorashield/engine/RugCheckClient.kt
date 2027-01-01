package com.squeezecoin.pandorashield.engine

data class RugCheckSnapshot(
    val ok: Boolean,
    val error: String? = null,
    val holders: HolderSnapshot = HolderSnapshot(false),
    val holderCount: Int? = null,
    val mintAuthority: String? = null,
    val freezeAuthority: String? = null,
    val supply: String? = null,
)

/**
 * Free RugCheck report. Used as a holder cross-check when public RPC
 * getTokenLargestAccounts is rate-limited. No API key.
 */
class RugCheckClient(
    private val baseUrl: String = "https://api.rugcheck.xyz/v1/tokens",
) {
    suspend fun fetch(mint: String): RugCheckSnapshot {
        val res = HttpJson.get("$baseUrl/$mint/report")
        if (!res.ok || res.json == null) return RugCheckSnapshot(false, res.error ?: "RugCheck unavailable")
        val top = res.json.optJSONArray("topHolders")
        val holders = if (top == null || top.length() == 0) {
            HolderSnapshot(false, "RugCheck report has no topHolders")
        } else {
            var top10 = 0.0
            var top1 = 0.0
            val n = minOf(10, top.length())
            val addresses = mutableListOf<String>()
            for (i in 0 until n) {
                val row = top.optJSONObject(i) ?: continue
                val pct = row.optDouble("pct")
                if (pct.isNaN()) continue
                top10 += pct
                if (i == 0) top1 = pct
                row.optString("address").takeIf { it.isNotBlank() }?.let { addresses += it }
            }
            HolderSnapshot(true, top10Pct = top10, topWalletPct = top1, accounts = top.length(), addresses = addresses)
        }
        val token = res.json.optJSONObject("token")
        fun auth(key: String): String? {
            if (token == null || !token.has(key)) return null
            return if (token.isNull(key)) "no" else "yes"
        }
        return RugCheckSnapshot(
            ok = true,
            holders = holders,
            holderCount = res.json.optInt("totalHolders").takeIf { res.json.has("totalHolders") },
            mintAuthority = auth("mintAuthority"),
            freezeAuthority = auth("freezeAuthority"),
            supply = token?.optString("supply")?.takeIf { it.isNotBlank() && it != "null" },
        )
    }
}
