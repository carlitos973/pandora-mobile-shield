package com.squeezecoin.pandorashield.engine

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class VitalsCache(private val file: File?) {
    private val memory = LinkedHashMap<String, Pair<Long, TokenVitals>>()

    @Synchronized
    fun get(mint: String, maxAgeMs: Long = 10 * 60_000L): TokenVitals? {
        memory[mint]?.let { (at, v) ->
            if (System.currentTimeMillis() - at <= maxAgeMs) return v
        }
        val disk = readDisk()[mint] ?: return memory[mint]?.second
        memory[mint] = disk
        return if (System.currentTimeMillis() - disk.first <= maxAgeMs) disk.second else disk.second.copy(fromCache = true)
    }

    @Synchronized
    fun put(vitals: TokenVitals) {
        memory[vitals.mint] = System.currentTimeMillis() to vitals
        val all = readDisk().toMutableMap()
        all[vitals.mint] = memory[vitals.mint]!!
        writeDisk(all)
    }

    private fun readDisk(): Map<String, Pair<Long, TokenVitals>> {
        val f = file ?: return emptyMap()
        if (!f.exists()) return emptyMap()
        return try {
            val root = JSONObject(f.readText())
            val out = mutableMapOf<String, Pair<Long, TokenVitals>>()
            root.keys().forEach { mint ->
                val row = root.getJSONObject(mint)
                out[mint] = row.getLong("at") to fromJson(row.getJSONObject("vitals"))
            }
            out
        } catch (e: Exception) {
            ShieldLog.w("Vitals cache read failed", e)
            emptyMap()
        }
    }

    private fun writeDisk(all: Map<String, Pair<Long, TokenVitals>>) {
        val f = file ?: return
        try {
            val root = JSONObject()
            all.forEach { (mint, pair) ->
                root.put(mint, JSONObject().put("at", pair.first).put("vitals", toJson(pair.second)))
            }
            f.writeText(root.toString())
        } catch (e: Exception) {
            ShieldLog.w("Vitals cache write failed", e)
        }
    }

    companion object {
        fun toJson(v: TokenVitals): JSONObject = JSONObject()
            .put("mint", v.mint)
            .put("name", v.name)
            .put("symbol", v.symbol)
            .put("imageUrl", v.imageUrl)
            .put("priceUsd", v.priceUsd)
            .put("fdvUsd", v.fdvUsd)
            .put("marketCapUsd", v.marketCapUsd)
            .put("liquidityUsd", v.liquidityUsd)
            .put("mainPoolLiquidityUsd", v.mainPoolLiquidityUsd)
            .put("bondingCurveUsd", v.bondingCurveUsd)
            .put("totalPoolCount", v.totalPoolCount)
            .put("volumeH24Usd", v.volumeH24Usd)
            .put("firstPoolAgeHours", v.firstPoolAgeHours)
            .put("poolCount", v.poolCount)
            .put("holdersCount", v.holdersCount)
            .put("top10Pct", v.top10Pct)
            .put("mintAuthority", v.mintAuthority)
            .put("freezeAuthority", v.freezeAuthority)
            .put("isHoneypot", v.isHoneypot)
            .put("developerHoldingPct", v.developerHoldingPct)
            .put("source", v.source)
            .put("gaps", JSONArray(v.gaps))

        fun fromJson(o: JSONObject): TokenVitals {
            val gaps = mutableListOf<String>()
            val arr = o.optJSONArray("gaps")
            if (arr != null) for (i in 0 until arr.length()) gaps += arr.optString(i)
            fun d(k: String) = if (o.isNull(k)) null else o.optDouble(k).takeIf { !it.isNaN() }
            fun i(k: String) = if (o.isNull(k) || !o.has(k)) null else o.optInt(k)
            fun s(k: String) = o.optString(k).takeIf { it.isNotBlank() && it != "null" }
            return TokenVitals(
                mint = o.getString("mint"),
                name = s("name"),
                symbol = s("symbol"),
                imageUrl = s("imageUrl"),
                priceUsd = d("priceUsd"),
                fdvUsd = d("fdvUsd"),
                marketCapUsd = d("marketCapUsd"),
                liquidityUsd = d("liquidityUsd"),
                mainPoolLiquidityUsd = d("mainPoolLiquidityUsd"),
                bondingCurveUsd = d("bondingCurveUsd"),
                totalPoolCount = i("totalPoolCount"),
                volumeH24Usd = d("volumeH24Usd"),
                firstPoolAgeHours = d("firstPoolAgeHours"),
                poolCount = i("poolCount"),
                holdersCount = i("holdersCount"),
                top10Pct = d("top10Pct"),
                mintAuthority = s("mintAuthority"),
                freezeAuthority = s("freezeAuthority"),
                isHoneypot = s("isHoneypot"),
                developerHoldingPct = d("developerHoldingPct"),
                source = s("source") ?: "cache",
                gaps = gaps,
                fromCache = true,
            )
        }
    }
}
