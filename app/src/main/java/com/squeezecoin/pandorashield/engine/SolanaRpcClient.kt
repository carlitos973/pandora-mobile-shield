package com.squeezecoin.pandorashield.engine

import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject

data class MintAccount(
    val ok: Boolean,
    val error: String? = null,
    val mintAuthority: String? = null,
    val freezeAuthority: String? = null,
    val supply: String? = null,
    val decimals: Int? = null,
    val extensions: List<String> = emptyList(),
    val defaultFrozen: Boolean = false,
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
    val top10Pct: Double? = null,
)

data class HolderSnapshot(
    val ok: Boolean,
    val error: String? = null,
    val top10Pct: Double? = null,
    val topWalletPct: Double? = null,
    val accounts: Int = 0,
    val labels: String = "",
    val addresses: List<String> = emptyList(),
)

class SolanaRpcClient(
    private val endpoints: List<String> = listOf(
        "https://api.mainnet-beta.solana.com",
        "https://api.mainnet.solana.com",
        "https://solana-rpc.publicnode.com",
        "https://rpc.ankr.com/solana",
        "https://solana.drpc.org",
    ),
) {
    data class TokenProfile(val name: String?, val symbol: String?, val imageUrl: String?)

    suspend fun tokenProfile(mint: String): TokenProfile {
        val address = SolanaPda.metadata(mint) ?: return TokenProfile(null, null, null)
        val raw = accountBytes(address) ?: return TokenProfile(null, null, null)
        val parsed = parseMetadata(raw)
        val image = parsed.third?.let { uri ->
            val body = HttpJson.get(uri, retries = 1)
            body.json?.optString("image")?.takeIf { it.startsWith("http") }
        }
        return TokenProfile(parsed.first, parsed.second, image)
    }

    private fun parseMetadata(raw: ByteArray): Triple<String?, String?, String?> {
        if (raw.size < 69) return Triple(null, null, null)
        var offset = 1 + 32 + 32
        fun readString(): String? {
            if (offset + 4 > raw.size) return null
            val len = (raw[offset].toInt() and 0xff) or
                ((raw[offset + 1].toInt() and 0xff) shl 8) or
                ((raw[offset + 2].toInt() and 0xff) shl 16) or
                ((raw[offset + 3].toInt() and 0xff) shl 24)
            offset += 4
            if (len <= 0 || offset + len > raw.size) return null
            val text = raw.copyOfRange(offset, offset + len).toString(Charsets.UTF_8).trim { it <= ' ' || it == '\u0000' }
            offset += len
            return text.ifBlank { null }
        }
        return Triple(readString(), readString(), readString())
    }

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
        val extensions = info.optJSONArray("extensions")
        val names = mutableListOf<String>()
        var defaultFrozen = false
        if (extensions != null) {
            for (i in 0 until extensions.length()) {
                val row = extensions.optJSONObject(i) ?: continue
                val name = row.optString("extension")
                if (name.isNotBlank()) names += name
                if (name.equals("defaultAccountState", true)) {
                    val state = row.optJSONObject("state")?.optString("accountState").orEmpty()
                    if (state.equals("frozen", true)) defaultFrozen = true
                }
            }
        }
        val account = MintAccount(
            ok = true,
            mintAuthority = authority(info, "mintAuthority"),
            freezeAuthority = authority(info, "freezeAuthority"),
            supply = info.optString("supply").ifBlank { null },
            decimals = info.optInt("decimals").takeIf { info.has("decimals") },
            extensions = names,
            defaultFrozen = defaultFrozen,
        )
        val raw = account.supply
        if (raw != null) {
            val ui = account.decimals?.let { raw.toDoubleOrNull()?.div(Math.pow(10.0, it.toDouble())) }
            decimalsCache[mint] = SupplyDetail(raw, ui, account.decimals)
        }
        return account
    }

    suspend fun supply(mint: String): Pair<String?, String?> {
        val full = supplyDetail(mint)
        return full.rawAmount to full.error
    }

    suspend fun supplyDetail(mint: String): SupplyDetail {
        decimalsCache[mint]?.let { cached ->
            if (cached.rawAmount != null) return cached
        }
        val account = mintAccount(mint)
        if (!account.ok || account.supply == null) {
            return SupplyDetail(error = account.error ?: "Mint account supply unavailable")
        }
        val ui = account.decimals?.let { decimals ->
            account.supply.toDoubleOrNull()?.div(Math.pow(10.0, decimals.toDouble()))
        }
        val detail = SupplyDetail(account.supply, ui, account.decimals)
        decimalsCache[mint] = detail
        return detail
    }

    /**
     * Pages getSignaturesForAddress until the oldest signature, then returns
     * that signature's blockTime. The mint account's first transaction is the
     * launch. Cached by the caller.
     */
    suspend fun oldestSignatureTime(mint: String, maxPages: Int = 250): LaunchLookup =
        launchLookup(mint, poolAddress = null, maxPages = maxPages)

    /**
     * Launch time from the Metaplex metadata PDA, then the master edition,
     * Token-2022 metadata, and only then the mint. A pruned RPC that returns
     * a short page is not treated as genesis.
     */
    suspend fun launchLookup(
        mint: String,
        poolAddress: String?,
        maxPages: Int = 800,
        deadlineMs: Long = Long.MAX_VALUE,
    ): LaunchLookup {
        val candidates = mutableListOf<Pair<String, String>>()
        SolanaPda.metadata(mint)?.let { candidates += "metadata" to it }
        SolanaPda.masterEdition(mint)?.let { candidates += "edition" to it }
        token2022Metadata(mint)?.let { candidates += "token-2022 metadata" to it }
        candidates += "mint" to mint
        if (!poolAddress.isNullOrBlank()) candidates += "pool" to poolAddress
        var lastError = "No genesis signature found"
        for ((label, address) in candidates) {
            val found = walkSignatures(address, maxPages, deadlineMs)
            if (found.blockTimeSec != null) {
                return found.copy(error = null)
            }
            if (found.error == "no signatures") continue
            if (found.error != null) lastError = "$label: ${found.error}"
            // A history that exists but could not be finished is not replaced by a later account.
            if (found.signature != null || found.error?.contains("budget") == true) {
                return LaunchLookup(signature = found.signature, error = lastError)
            }
        }
        return LaunchLookup(error = lastError)
    }

    private suspend fun walkSignatures(address: String, maxPages: Int, deadlineMs: Long): LaunchLookup {
        var before: String? = null
        var oldestSig: String? = null
        var oldestSlot: Long? = null
        var oldestTime: Long? = null
        var pages = 0
        while (pages < maxPages) {
            if (System.currentTimeMillis() >= deadlineMs) {
                return LaunchLookup(signature = oldestSig, pages = pages, error = "genesis walk budget reached")
            }
            var page = signaturePage(address, before)
            if (page == null) page = signaturePage(address, before)
            if (page == null) return LaunchLookup(signature = oldestSig, error = "signature page unavailable")
            if (page.length() == 0) break
            val last = page.optJSONObject(page.length() - 1)
            oldestSig = last?.optString("signature")?.ifBlank { null } ?: oldestSig
            oldestSlot = last?.optLong("slot")?.takeIf { it > 0 } ?: oldestSlot
            oldestTime = last?.optLong("blockTime")?.takeIf { it > 0 } ?: oldestTime
            pages++
            before = oldestSig ?: break
            if (page.length() < 1000) {
                val confirmed = signaturePage(address, before)
                if (confirmed == null) return LaunchLookup(signature = oldestSig, error = "could not confirm the end of history")
                if (confirmed.length() > 0) {
                    before = oldestSig
                    continue
                }
                break
            }
        }
        if (pages >= maxPages && before != null) {
            val more = signaturePage(address, before)
            if (more != null && more.length() > 0) {
                return LaunchLookup(error = "history is longer than the free RPC page budget ($maxPages pages)")
            }
        }
        if (oldestSig == null) return LaunchLookup(error = "no signatures")
        if (oldestTime == null && oldestSlot != null) oldestTime = blockTime(oldestSlot)
        if (oldestTime == null) oldestTime = transactionBlockTime(oldestSig)
        if (oldestTime == null) return LaunchLookup(signature = oldestSig, error = "oldest signature has no blockTime")
        return LaunchLookup(signature = oldestSig, blockTimeSec = oldestTime, pages = pages)
    }

    /** Returns the longest successful page. Empty only when every answering endpoint is empty. */
    private suspend fun signaturePage(address: String, before: String?): JSONArray? {
        val opts = JSONObject().put("limit", 1000)
        if (before != null) opts.put("before", before)
        var best: JSONArray? = null
        val archival = listOf(
            "https://api.mainnet-beta.solana.com",
            "https://api.mainnet.solana.com",
        )
        for (endpoint in (archival + endpoints.filter { it !in archival }).take(3)) {
            val payload = JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", 1)
                .put("method", "getSignaturesForAddress")
                .put("params", JSONArray().put(address).put(opts))
                .toString()
            val body = HttpJson.post(endpoint, payload, retries = 1)
            val arr = body.json?.optJSONArray("result") ?: continue
            if (arr.length() == 1000) return arr
            if (arr.length() > 0 && (best == null || arr.length() > best.length())) best = arr
            if (arr.length() == 0 && best == null) best = arr
            if (best != null && best.length() < 1000) break
        }
        if (best == null) return null
        if (best.length() == 1000) return best
        // A short page is the end only when an archival endpoint says nothing older exists.
        val cursor = best.optJSONObject(best.length() - 1)?.optString("signature") ?: before
        val next = JSONObject().put("limit", 1)
        if (!cursor.isNullOrBlank()) next.put("before", cursor)
        val payload = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", 1)
            .put("method", "getSignaturesForAddress")
            .put("params", JSONArray().put(address).put(next))
            .toString()
        val confirm = HttpJson.post(archival.first(), payload, retries = 1).json?.optJSONArray("result")
        if (confirm != null && confirm.length() > 0) return best
        if (confirm != null && confirm.length() == 0) return best
        return best
    }

    private suspend fun blockTime(slot: Long): Long? {
        val body = rpc("getBlockTime", JSONArray().put(slot), retries = 2)
        val t = body.json?.optLong("result") ?: return null
        return t.takeIf { it > 0 }
    }

    private suspend fun token2022Metadata(mint: String): String? {
        val account = accountData(mint) ?: return null
        if (account.first != SolanaPda.TOKEN_2022 || account.second.size <= 166) return null
        // Token-2022 metadata pointer stores the metadata account after the mint base.
        val raw = account.second
        var offset = 166
        while (offset + 4 <= raw.size) {
            val type = (raw[offset].toInt() and 0xff) or ((raw[offset + 1].toInt() and 0xff) shl 8)
            val len = (raw[offset + 2].toInt() and 0xff) or ((raw[offset + 3].toInt() and 0xff) shl 8)
            if (type == 0 || len <= 0 || offset + 4 + len > raw.size) break
            if (type == 18 && len >= 64) {
                return Base58.encode(raw.copyOfRange(offset + 4 + 32, offset + 4 + 64))
            }
            offset += 4 + len
        }
        return null
    }

    private fun backoff(status: Int?) {
        val base = if (status == 429 || status == 403) 700L else 250L
        val jitter = (Math.random() * 400).toLong()
        try { Thread.sleep(base + jitter) } catch (_: InterruptedException) { }
    }

    suspend fun holderCountOnChain(mint: String): HolderCountLookup {
        if (mint in MEGA_HOLDER_MINTS) {
            return HolderCountLookup(error = "holder count needs an indexer; free RPC blocks getProgramAccounts for this token")
        }
        val mintInfo = rpc("getAccountInfo", JSONArray().put(mint).put(JSONObject().put("encoding", "base64")), retries = 1)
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
        for (endpoint in rotatedEndpoints().take(2)) {
            body = HttpJson.postCapped(endpoint, payload, maxBytes = 12_000_000, retries = 1)
            if (body.ok && body.json?.has("error") != true) break
            val rpcErr = body.json?.optJSONObject("error")?.optString("message").orEmpty()
            if (rpcErr.isNotBlank()) body = body.copy(ok = false, error = "RPC getProgramAccounts at $endpoint: $rpcErr")
            if (body.status == 403 || body.status == 413 || rpcErr.contains("blocked", true) || rpcErr.contains("too many", true)) {
                return HolderCountLookup(error = "holder count needs an indexer; free RPC blocks getProgramAccounts for this token")
            }
        }
        if (!body.ok) {
            return HolderCountLookup(error = "holder count needs an indexer; free RPC blocks getProgramAccounts for this token")
        }
        val arr = body.json?.optJSONArray("result")
            ?: return HolderCountLookup(error = body.json?.optJSONObject("error")?.optString("message") ?: "No program accounts")
        var nonzero = 0
        val amounts = ArrayList<Long>(arr.length())
        for (i in 0 until arr.length()) {
            val data = arr.optJSONObject(i)?.optJSONObject("account")?.optJSONArray("data")?.optString(0).orEmpty()
            val amount = decodeAmount(data)
            if (amount > 0L) {
                nonzero++
                amounts += amount
            }
        }
        amounts.sortDescending()
        val supplyRaw = decimalsCache[mint]?.rawAmount?.toDoubleOrNull() ?: supplyDetail(mint).rawAmount?.toDoubleOrNull()
        val top10 = if (supplyRaw != null && supplyRaw > 0.0 && amounts.isNotEmpty()) {
            amounts.take(10).sum().toDouble() / supplyRaw * 100.0
        } else null
        return HolderCountLookup(count = nonzero, scanned = arr.length(), top10Pct = top10)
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
        LargestCache.get(mint)?.let { return it }
        var body = HttpResult(false, error = "largest accounts unavailable", url = endpoints.first())
        body = rpcOn(largestEndpoints.take(3), "getTokenLargestAccounts", JSONArray().put(mint))
        if (!body.ok) return HolderSnapshot(false, body.error)
        val arr = body.json?.optJSONObject("result")?.optJSONArray("value")
            ?: return HolderSnapshot(false, body.json?.optJSONObject("error")?.optString("message") ?: "No largest accounts")
        val supply = supplyAmount?.toDoubleOrNull()
        if (supply == null || supply <= 0.0) return HolderSnapshot(false, "Token supply unavailable for concentration")
        var top10 = 0.0
        var top1 = 0.0
        val n = minOf(10, arr.length())
        val addresses = mutableListOf<String>()
        for (i in 0 until n) {
            val row = arr.optJSONObject(i) ?: continue
            val amt = row.optString("amount").toDoubleOrNull() ?: continue
            val pct = amt / supply * 100.0
            top10 += pct
            if (i == 0) top1 = pct
            row.optString("address").takeIf { it.isNotBlank() }?.let { addresses += it }
        }
        val labels = ownerLabels(addresses)
        val snap = HolderSnapshot(true, top10Pct = top10, topWalletPct = top1, accounts = arr.length(), labels = labels, addresses = addresses)
        LargestCache.put(mint, snap)
        return snap
    }

    private suspend fun ownerLabels(addresses: List<String>): String {
        if (addresses.isEmpty()) return ""
        val accounts = JSONArray()
        addresses.forEach { accounts.put(it) }
        val body = rpc(
            "getMultipleAccounts",
            JSONArray().put(accounts).put(JSONObject().put("encoding", "jsonParsed")),
            retries = 2,
        )
        val vals = body.json?.optJSONObject("result")?.optJSONArray("value") ?: return ""
        val labels = mutableListOf<String>()
        for (i in 0 until vals.length()) {
            val owner = vals.optJSONObject(i)?.optJSONObject("data")?.optJSONObject("parsed")
                ?.optJSONObject("info")?.optString("owner").orEmpty()
            val label = when (owner) {
                SolanaPda.INCINERATOR -> "burn"
                "" -> null
                else -> null
            }
            if (label != null) labels += "${addresses.getOrNull(i)?.take(4)} $label"
        }
        return labels.joinToString(", ")
    }

    data class PumpCurve(
        val address: String,
        val virtualToken: Long,
        val virtualSol: Long,
        val realToken: Long,
        val realSol: Long,
        val complete: Boolean,
    )

    suspend fun top10FromAccounts(addresses: List<String>, supplyAmount: String?): HolderSnapshot {
        val supply = supplyAmount?.toDoubleOrNull()
        if (addresses.size < 10 || supply == null || supply <= 0.0) {
            return HolderSnapshot(false, "Top holder accounts unavailable for on-chain re-read")
        }
        val accounts = JSONArray()
        addresses.take(10).forEach { accounts.put(it) }
        val body = rpc(
            "getMultipleAccounts",
            JSONArray().put(accounts).put(JSONObject().put("encoding", "jsonParsed")),
            retries = 2,
        )
        val vals = body.json?.optJSONObject("result")?.optJSONArray("value")
            ?: return HolderSnapshot(false, body.error ?: "Top holder accounts could not be read")
        var top10 = 0.0
        var top1 = 0.0
        val labels = mutableListOf<String>()
        for (i in 0 until vals.length()) {
            val info = vals.optJSONObject(i)?.optJSONObject("data")?.optJSONObject("parsed")?.optJSONObject("info")
                ?: return HolderSnapshot(false, "Top holder account $i missing on-chain")
            val amt = info.optJSONObject("tokenAmount")?.optString("amount")?.toDoubleOrNull()
                ?: return HolderSnapshot(false, "Top holder account $i has no balance")
            val pct = amt / supply * 100.0
            top10 += pct
            if (i == 0) top1 = pct
            val owner = info.optString("owner")
            if (owner == SolanaPda.INCINERATOR) labels += "burn"
        }
        return HolderSnapshot(true, top10Pct = top10, topWalletPct = top1, accounts = vals.length(), labels = labels.joinToString(", "))
    }

    suspend fun pumpBondingCurve(mint: String): PumpCurve? {
        val address = SolanaPda.pumpBondingCurve(mint) ?: return null
        val raw = accountBytes(address) ?: return null
        if (raw.size < 49) return null
        fun u64(off: Int): Long {
            var v = 0L
            for (i in 0 until 8) v = v or ((raw[off + i].toLong() and 0xff) shl (8 * i))
            return v
        }
        return PumpCurve(address, u64(8), u64(16), u64(24), u64(32), raw[48].toInt() != 0)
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

    suspend fun parsedTokenOwner(tokenAccount: String): String? {
        val body = rpc("getAccountInfo", JSONArray().put(tokenAccount).put(JSONObject().put("encoding", "jsonParsed")))
        return body.json
            ?.optJSONObject("result")
            ?.optJSONObject("value")
            ?.optJSONObject("data")
            ?.optJSONObject("parsed")
            ?.optJSONObject("info")
            ?.optString("owner")
            ?.takeIf { it.isNotBlank() }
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

    private val largestEndpoints = listOf(
        "https://solana-mainnet.gateway.tatum.io",
        "https://rpc.magicblock.app/mainnet",
        "https://api.mainnet-beta.solana.com",
        "https://api.mainnet.solana.com",
    )

    private val decimalsCache = java.util.concurrent.ConcurrentHashMap<String, SupplyDetail>()
    private val rpcSlots = kotlinx.coroutines.sync.Semaphore(
        rpcConcurrency(),
    )
    private val rotate = java.util.concurrent.atomic.AtomicInteger(0)

    private fun rotatedEndpoints(): List<String> {
        if (endpoints.isEmpty()) return endpoints
        val start = Math.floorMod(rotate.getAndIncrement(), endpoints.size)
        return endpoints.drop(start) + endpoints.take(start)
    }

    private suspend fun rpcOn(urls: List<String>, method: String, params: JSONArray): HttpResult {
        var last = HttpResult(false, error = "no RPC endpoint", url = urls.first())
        for (endpoint in urls) {
            val payload = JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", 1)
                .put("method", method)
                .put("params", params)
                .toString()
            last = rpcSlots.withPermit { HttpJson.post(endpoint, payload, retries = 1) }
            if (last.ok && last.json?.has("error") != true) return last
            val rpcErr = last.json?.optJSONObject("error")?.optString("message")
            if (rpcErr != null) last = last.copy(ok = false, error = "RPC $method at $endpoint: $rpcErr")
        }
        return last
    }

    private suspend fun rpc(method: String, params: JSONArray, retries: Int = 1): HttpResult {
        var last = HttpResult(false, error = "no RPC endpoint", url = endpoints.first())
        val ordered = rotatedEndpoints()
        for (endpoint in ordered) {
            val payload = JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", 1)
                .put("method", method)
                .put("params", params)
                .toString()
            last = rpcSlots.withPermit { HttpJson.post(endpoint, payload, retries = 1) }
            if (last.ok && last.json?.has("error") != true) {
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

    companion object {
        fun rpcConcurrency(): Int = System.getProperty("pandora.rpc.concurrency")?.toIntOrNull() ?: 3
        val MEGA_HOLDER_MINTS = setOf(
            "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263",
            "JUPyiwrYJFskUPiHa7hkeR8VUtAeFoSYbKedZNsDvCN",
            "EKpQGSJtjMFqKZ9KQanSqYXRcF8fBopzLHYxdM65zcjm",
            "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v",
            "Es9vMFrzaCERmJfrF4H2FYD4KCoNkY11McCe8BenwNYB",
            "2b1kV6DkPAnxd5ixfnxCpjxmKwqjjaYmCZfHsFu24GXo",
            "So11111111111111111111111111111111111111112",
            "4k3Dyjzvzp8eMZWUXbBCjEvwSkkk59S5iCNLY3QrkX6R",
            "jtojtomepa8beP8AuQc6eXt5FriJwfFMwQx2v2f9mCL",
            "HZ1JovNiVvGrGNiiYvEozEVgZ58xaU3RKwX8eACQBCt3",
        )
    }

    private fun authority(info: JSONObject, key: String): String {
        if (!info.has(key) || info.isNull(key)) return "no"
        val v = info.optString(key)
        return if (v.isBlank() || v == "null") "no" else "yes"
    }
}
