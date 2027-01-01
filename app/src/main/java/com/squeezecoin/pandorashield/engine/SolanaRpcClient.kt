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

data class VaultBalance(val mint: String, val uiAmount: Double)

data class SupplyDetail(
    val rawAmount: String? = null,
    val uiAmount: Double? = null,
    val decimals: Int? = null,
    val error: String? = null,
)

data class LaunchLookup(
    val signature: String? = null,
    val blockTimeSec: Long? = null,
    val pages: Int = 0,
    val error: String? = null,
)

data class HolderCountLookup(
    val count: Int? = null,
    val scanned: Int = 0,
    val error: String? = null,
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
        "https://solana-rpc.publicnode.com",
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
        val full = supplyDetail(mint)
        return full.rawAmount to full.error
    }

    suspend fun supplyDetail(mint: String): SupplyDetail {
        val body = rpc("getTokenSupply", JSONArray().put(mint))
        if (!body.ok) return SupplyDetail(error = body.error)
        val value = body.json?.optJSONObject("result")?.optJSONObject("value")
            ?: return SupplyDetail(error = body.json?.optJSONObject("error")?.optString("message") ?: "No token supply")
        val ui = value.optString("uiAmountString").toDoubleOrNull()
            ?: value.optDouble("uiAmount").takeIf { !it.isNaN() }
        return SupplyDetail(
            rawAmount = value.optString("amount").ifBlank { null },
            uiAmount = ui,
            decimals = value.optInt("decimals").takeIf { value.has("decimals") },
        )
    }

    /**
     * Pages getSignaturesForAddress until the oldest signature, then returns
     * that signature's blockTime. The mint account's first transaction is the
     * launch. Cached by the caller.
     */
    suspend fun oldestSignatureTime(mint: String, maxPages: Int = 250): LaunchLookup {
        var before: String? = null
        var oldestSig: String? = null
        var oldestTime: Long? = null
        var pages = 0
        while (pages < maxPages) {
            val opts = JSONObject().put("limit", 1000)
            if (before != null) opts.put("before", before)
            var body = rpc("getSignaturesForAddress", JSONArray().put(mint).put(opts), retries = 2)
            if (!body.ok) {
                preferredEndpoint = null
                try { Thread.sleep(800) } catch (_: InterruptedException) { }
                body = rpc("getSignaturesForAddress", JSONArray().put(mint).put(opts), retries = 2)
            }
            if (!body.ok) return LaunchLookup(signature = oldestSig, error = body.error ?: "signature history unavailable")
            var arr = body.json?.optJSONArray("result")
            if (arr == null || arr.length() == 0) {
                val continued = signaturesFromAnyEndpoint(mint, before)
                if (continued == null) {
                    return LaunchLookup(signature = oldestSig, error = "Free RPC could not confirm the end of mint history.")
                }
                if (continued.length() == 0) break
                arr = continued
            }
            val last = arr.optJSONObject(arr.length() - 1)
            oldestSig = last?.optString("signature")?.ifBlank { null } ?: oldestSig
            oldestTime = last?.optLong("blockTime")?.takeIf { it > 0 } ?: oldestTime
            pages++
            before = oldestSig ?: break
        }
        if (pages >= maxPages && before != null) {
            return LaunchLookup(error = "Mint history is longer than the free RPC page budget ($maxPages pages).")
        }
        if (oldestSig == null) return LaunchLookup(error = "No signatures found for this mint")
        if (oldestTime == null) {
            oldestTime = transactionBlockTime(oldestSig)
        }
        if (oldestTime == null) return LaunchLookup(signature = oldestSig, error = "Oldest signature has no blockTime")
        return LaunchLookup(signature = oldestSig, blockTimeSec = oldestTime, pages = pages)
    }

    suspend fun holderCountOnChain(mint: String): HolderCountLookup {
        val mintInfo = rpc("getAccountInfo", JSONArray().put(mint).put(JSONObject().put("encoding", "base64")), retries = 2)
        val program = mintInfo.json?.optJSONObject("result")?.optJSONObject("value")?.optString("owner")
            ?: "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA"
        val filters = JSONArray()
        if (program == "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA") {
            filters.put(JSONObject().put("dataSize", 165))
        }
        filters.put(JSONObject().put("memcmp", JSONObject().put("offset", 0).put("bytes", mint)))
        val cfg = JSONObject()
            .put("encoding", "base64")
            .put("dataSlice", JSONObject().put("offset", 64).put("length", 8))
            .put("filters", filters)
        val payload = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", 1)
            .put("method", "getProgramAccounts")
            .put("params", JSONArray().put(program).put(cfg))
            .toString()
        var body = HttpResult(false, error = "no RPC endpoint", url = endpoints.first())
        for (endpoint in endpoints) {
            body = HttpJson.postCapped(endpoint, payload, maxBytes = 12_000_000, retries = 1)
            if (body.ok && body.json?.has("error") != true) break
            val rpcErr = body.json?.optJSONObject("error")?.optString("message")
            if (rpcErr != null) body = body.copy(ok = false, error = "RPC getProgramAccounts at $endpoint: $rpcErr")
        }
        if (!body.ok) return HolderCountLookup(error = body.error ?: "getProgramAccounts unavailable")
        val arr = body.json?.optJSONArray("result")
            ?: return HolderCountLookup(error = body.json?.optJSONObject("error")?.optString("message") ?: "No program accounts")
        var nonzero = 0
        for (i in 0 until arr.length()) {
            val data = arr.optJSONObject(i)?.optJSONObject("account")?.optJSONArray("data")?.optString(0).orEmpty()
            val amount = decodeAmount(data)
            if (amount > 0L) nonzero++
        }
        return HolderCountLookup(count = nonzero, scanned = arr.length())
    }

    private suspend fun signaturesFromAnyEndpoint(mint: String, before: String?): JSONArray? {
        val opts = JSONObject().put("limit", 1000)
        if (before != null) opts.put("before", before)
        var sawEmpty = false
        for (endpoint in endpoints) {
            val payload = JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", 1)
                .put("method", "getSignaturesForAddress")
                .put("params", JSONArray().put(mint).put(opts))
                .toString()
            val body = HttpJson.post(endpoint, payload, retries = 1)
            val arr = body.json?.optJSONArray("result")
            if (body.ok && arr != null && arr.length() > 0) return arr
            if (body.ok && arr != null && arr.length() == 0) sawEmpty = true
        }
        return if (sawEmpty) JSONArray() else null
    }

    private suspend fun transactionBlockTime(signature: String): Long? {
        val cfg = JSONObject().put("encoding", "json").put("maxSupportedTransactionVersion", 0)
        val body = rpc("getTransaction", JSONArray().put(signature).put(cfg), retries = 2)
        val t = body.json?.optJSONObject("result")?.optLong("blockTime") ?: return null
        return t.takeIf { it > 0 }
    }

    private fun decodeAmount(b64: String): Long {
        if (b64.isBlank()) return 0L
        return try {
            val raw = java.util.Base64.getDecoder().decode(b64)
            if (raw.size < 8) return 0L
            var v = 0L
            for (i in 0 until 8) v = v or ((raw[i].toLong() and 0xff) shl (8 * i))
            v
        } catch (_: Exception) {
            0L
        }
    }

    suspend fun largestAccounts(mint: String, supplyAmount: String?): HolderSnapshot {
        var body = rpc("getTokenLargestAccounts", JSONArray().put(mint), retries = 2)
        if (!body.ok) {
            try { Thread.sleep(1_200) } catch (_: InterruptedException) { }
            preferredEndpoint = null
            body = rpc("getTokenLargestAccounts", JSONArray().put(mint), retries = 2)
        }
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

    suspend fun accountBytes(address: String): ByteArray? = accountData(address)?.second

    suspend fun accountData(address: String): Pair<String, ByteArray>? {
        val body = rpc("getAccountInfo", JSONArray().put(address).put(JSONObject().put("encoding", "base64")))
        val value = body.json?.optJSONObject("result")?.optJSONObject("value") ?: return null
        val owner = value.optString("owner")
        val data = value.optJSONArray("data") ?: return null
        val b64 = data.optString(0)
        if (b64.isBlank()) return null
        return try {
            owner to java.util.Base64.getDecoder().decode(b64)
        } catch (_: Exception) {
            null
        }
    }

    suspend fun tokenAccountsByOwner(owner: String): List<VaultBalance> {
        val out = mutableListOf<VaultBalance>()
        for (program in listOf(
            "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA",
            "TokenzQdBNbLqP5VEhdkAS6EPFLC1PHnBqCXEpPxuEb",
        )) {
            val body = rpc(
                "getTokenAccountsByOwner",
                JSONArray().put(owner).put(JSONObject().put("programId", program)).put(JSONObject().put("encoding", "jsonParsed")),
            )
            val arr = body.json?.optJSONObject("result")?.optJSONArray("value") ?: continue
            for (i in 0 until arr.length()) {
                val info = arr.optJSONObject(i)?.optJSONObject("account")?.optJSONObject("data")
                    ?.optJSONObject("parsed")?.optJSONObject("info") ?: continue
                val mint = info.optString("mint")
                val amt = info.optJSONObject("tokenAmount")?.optString("uiAmountString")?.toDoubleOrNull() ?: continue
                out += VaultBalance(mint, amt)
            }
        }
        return out
    }

    suspend fun tokenBalances(addresses: List<String>): List<VaultBalance> {
        if (addresses.isEmpty()) return emptyList()
        val out = mutableListOf<VaultBalance>()
        addresses.chunked(100).forEach { chunk ->
            val arr = JSONArray()
            chunk.forEach { arr.put(it) }
            val body = rpc("getMultipleAccounts", JSONArray().put(arr).put(JSONObject().put("encoding", "jsonParsed")))
            val vals = body.json?.optJSONObject("result")?.optJSONArray("value") ?: return@forEach
            for (i in 0 until vals.length()) {
                val info = vals.optJSONObject(i)?.optJSONObject("data")?.optJSONObject("parsed")?.optJSONObject("info") ?: continue
                if (vals.optJSONObject(i)?.optJSONObject("data")?.optJSONObject("parsed")?.optString("type") != "account") continue
                val mint = info.optString("mint")
                val amt = info.optJSONObject("tokenAmount")?.optString("uiAmountString")?.toDoubleOrNull() ?: continue
                out += VaultBalance(mint, amt)
            }
        }
        return out
    }

    suspend fun concentratedSpotUsd(pool: String, tokenMint: String, quoteMint: String?, solPrice: Double?): Double? {
        val account = accountData(pool) ?: return null
        val raw = account.second
        val (sqrtOff, mintAOff, mintBOff) = when {
            account.first == "whirLbMiicVdio4qvUfM5KAg6Ct8VwpYzGff3uctyCc" && raw.size >= 213 -> Triple(65, 101, 181)
            account.first == "CAMMCzo5YL8w4VFF8KVHrK22GGUsp5VTaW7grrKgrWqK" && raw.size >= 269 -> Triple(253, 73, 105)
            else -> return null
        }
        val mintA = base58(raw.copyOfRange(mintAOff, mintAOff + 32))
        val mintB = base58(raw.copyOfRange(mintBOff, mintBOff + 32))
        val sqrt = u128(raw, sqrtOff)
        if (sqrt == java.math.BigInteger.ZERO) return null
        val rawPrice = sqrt.toDouble() / Math.pow(2.0, 64.0)
        val ratio = rawPrice * rawPrice
        val decA = supplyDetail(mintA).decimals ?: return null
        val decB = supplyDetail(mintB).decimals ?: return null
        val bPerA = ratio * Math.pow(10.0, (decA - decB).toDouble())
        val quoteUsd = when (quoteMint) {
            LiquidityMath.USDC, LiquidityMath.USDT -> 1.0
            LiquidityMath.SOL -> solPrice
            else -> if (mintA == LiquidityMath.SOL || mintB == LiquidityMath.SOL) solPrice else 1.0
        } ?: return null
        val tokenIsA = tokenMint == mintA
        val tokenIsB = tokenMint == mintB
        if (!tokenIsA && !tokenIsB) return null
        val tokenInQuote = if (tokenIsA) bPerA else if (bPerA == 0.0) return null else 1.0 / bPerA
        val quoteIsSol = quoteMint == LiquidityMath.SOL || mintA == LiquidityMath.SOL || mintB == LiquidityMath.SOL
        val quoteIsStable = quoteMint == LiquidityMath.USDC || quoteMint == LiquidityMath.USDT ||
            mintA == LiquidityMath.USDC || mintB == LiquidityMath.USDC || mintA == LiquidityMath.USDT || mintB == LiquidityMath.USDT
        return when {
            quoteIsStable && !quoteIsSol -> tokenInQuote
            quoteIsSol -> tokenInQuote * (solPrice ?: return null)
            else -> tokenInQuote * quoteUsd
        }
    }

    private fun u128(raw: ByteArray, offset: Int): java.math.BigInteger {
        var value = java.math.BigInteger.ZERO
        for (i in 15 downTo 0) {
            value = value.shiftLeft(8).or(java.math.BigInteger.valueOf(raw[offset + i].toLong() and 0xff))
        }
        return value
    }

    private fun base58(bytes: ByteArray): String {
        val alphabet = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"
        var num = java.math.BigInteger(1, bytes)
        val out = StringBuilder()
        val fiftyEight = java.math.BigInteger.valueOf(58)
        while (num > java.math.BigInteger.ZERO) {
            val div = num.divideAndRemainder(fiftyEight)
            num = div[0]
            out.append(alphabet[div[1].toInt()])
        }
        bytes.takeWhile { it.toInt() == 0 }.forEach { _ -> out.append('1') }
        return out.reverse().toString()
    }

    suspend fun simulate(base64Tx: String): HttpResult {
        val cfg = JSONObject()
            .put("encoding", "base64")
            .put("sigVerify", false)
            .put("replaceRecentBlockhash", true)
            .put("commitment", "processed")
        return rpc("simulateTransaction", JSONArray().put(base64Tx).put(cfg), retries = 3)
    }

    @Volatile private var preferredEndpoint: String? = null

    private suspend fun rpc(method: String, params: JSONArray, retries: Int = 3): HttpResult {
        var last = HttpResult(false, error = "no RPC endpoint", url = endpoints.first())
        val ordered = preferredEndpoint?.let { pref -> listOf(pref) + endpoints.filter { it != pref } } ?: endpoints
        for (endpoint in ordered) {
            val payload = JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", 1)
                .put("method", method)
                .put("params", params)
                .toString()
            last = HttpJson.post(endpoint, payload, retries = retries)
            if (last.ok && last.json?.has("error") != true) {
                preferredEndpoint = endpoint
                return last
            }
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
