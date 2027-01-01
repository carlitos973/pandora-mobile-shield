package com.squeezecoin.pandorashield.engine

import org.json.JSONArray
import org.json.JSONObject

data class MintAccount(
    val ok: Boolean,
    val error: String? = null,
    val mintAuthority: String? = null,
    val freezeAuthority: String? = null,
    val supply: String? = null,
    val decimals: Int? = null,
)

data class HolderSnapshot(
    val ok: Boolean,
    val error: String? = null,
    val top10Pct: Double? = null,
    val topWalletPct: Double? = null,
    val accounts: Int = 0,
)

class SolanaRpcClient(
    private val endpoints: List<String> = listOf(
        "https://api.mainnet-beta.solana.com",
        "https://api.mainnet.solana.com",
    ),
) {
    suspend fun mintAccount(mint: String): MintAccount {
        val body = rpc("getAccountInfo", JSONArray().put(mint).put(JSONObject().put("encoding", "jsonParsed")))
        if (!body.ok) return MintAccount(false, body.error)
        val info = body.json
            ?.optJSONObject("result")
            ?.optJSONObject("value")
            ?.optJSONObject("data")
            ?.optJSONObject("parsed")
            ?.optJSONObject("info")
            ?: return MintAccount(false, body.json?.optJSONObject("error")?.optString("message") ?: "Mint account not found")
        return MintAccount(
            ok = true,
            mintAuthority = authority(info, "mintAuthority"),
            freezeAuthority = authority(info, "freezeAuthority"),
            supply = info.optString("supply").ifBlank { null },
            decimals = info.optInt("decimals").takeIf { info.has("decimals") },
        )
    }

    suspend fun supply(mint: String): Pair<String?, String?> {
        val body = rpc("getTokenSupply", JSONArray().put(mint))
        if (!body.ok) return null to body.error
        val amount = body.json?.optJSONObject("result")?.optJSONObject("value")?.optString("amount")
        return amount to null
    }

    suspend fun largestAccounts(mint: String, supplyAmount: String?): HolderSnapshot {
        val body = rpc("getTokenLargestAccounts", JSONArray().put(mint), retries = 4)
        if (!body.ok) return HolderSnapshot(false, body.error)
        val arr = body.json?.optJSONObject("result")?.optJSONArray("value")
            ?: return HolderSnapshot(false, body.json?.optJSONObject("error")?.optString("message") ?: "No largest accounts")
        val supply = supplyAmount?.toDoubleOrNull()
        if (supply == null || supply <= 0.0) return HolderSnapshot(false, "Token supply unavailable for concentration")
        var top10 = 0.0
        var top1 = 0.0
        val n = minOf(10, arr.length())
        for (i in 0 until n) {
            val amt = arr.optJSONObject(i)?.optString("amount")?.toDoubleOrNull() ?: continue
            val pct = amt / supply * 100.0
            top10 += pct
            if (i == 0) top1 = pct
        }
        return HolderSnapshot(true, top10Pct = top10, topWalletPct = top1, accounts = arr.length())
    }

    suspend fun simulate(base64Tx: String): HttpResult {
        val cfg = JSONObject()
            .put("encoding", "base64")
            .put("sigVerify", false)
            .put("replaceRecentBlockhash", true)
            .put("commitment", "processed")
        return rpc("simulateTransaction", JSONArray().put(base64Tx).put(cfg), retries = 3)
    }

    private suspend fun rpc(method: String, params: JSONArray, retries: Int = 3): HttpResult {
        var last = HttpResult(false, error = "no RPC endpoint", url = endpoints.first())
        for (endpoint in endpoints) {
            val payload = JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", 1)
                .put("method", method)
                .put("params", params)
                .toString()
            last = HttpJson.post(endpoint, payload, retries = retries)
            if (last.ok && last.json?.has("error") != true) return last
            val rpcErr = last.json?.optJSONObject("error")?.optString("message")
            if (rpcErr != null) {
                last = last.copy(ok = false, error = "RPC $method at $endpoint: $rpcErr")
                ShieldLog.w(last.error ?: "rpc error")
            }
        }
        return last
    }

    private fun authority(info: JSONObject, key: String): String {
        if (!info.has(key) || info.isNull(key)) return "no"
        val v = info.optString(key)
        return if (v.isBlank() || v == "null") "no" else "yes"
    }
}
