package com.squeezecoin.pandorashield.engine

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Re-values pool vaults from chain. A feed reserve more than 2x the on-chain
 * value is marked stale and dropped from liquidity.
 */
class PoolChainVerifier(
    private val rpc: SolanaRpcClient = SolanaRpcClient(),
) {
    suspend fun verify(
        pools: List<PoolView>,
        tokenMint: String,
        tokenPriceUsd: Double?,
        solPriceUsd: Double?,
    ): List<PoolView> {
        if (tokenPriceUsd == null) return pools
        val gate = Semaphore(SolanaRpcClient.rpcConcurrency())
        return coroutineScope {
            pools.map { pool ->
                async {
                    gate.withPermit { verifyOne(pool, tokenMint, tokenPriceUsd, solPriceUsd) }
                }
            }.awaitAll()
        }
    }

    private suspend fun verifyOne(
        pool: PoolView,
        tokenMint: String,
        tokenPriceUsd: Double,
        solPriceUsd: Double?,
    ): PoolView {
        return pool.let { pool ->
            val address = pool.address ?: return@let pool
            if ((pool.reserveUsd ?: 0.0) < LiquidityMath.DUST_USD && (pool.dexLiquidityUsd ?: 0.0) < LiquidityMath.DUST_USD) {
                return@let pool
            }
            // Only pools that can count toward tradable liquidity need a vault read.
            if (LiquidityMath.isBondingCurve(pool.dex)) return@let pool
            if (!LiquidityMath.isRealQuote(pool.quoteSymbol ?: LiquidityMath.quoteSymbolFromName(pool.name), pool.quoteMint)) {
                return@let pool
            }
            val vaults = vaultsFor(address, tokenMint, pool.quoteMint)
            if (vaults.isEmpty()) {
                ShieldLog.w("No vaults resolved for pool $address")
                return@let pool.copy(note = "on-chain vaults unavailable")
            }
            var tokenAmt = 0.0
            var quoteAmt = 0.0
            vaults.forEach { v ->
                when (v.mint) {
                    tokenMint -> tokenAmt += v.uiAmount
                    pool.quoteMint -> quoteAmt += v.uiAmount
                    LiquidityMath.SOL -> if (pool.quoteMint == null || pool.quoteSymbol.equals("SOL", true)) quoteAmt += v.uiAmount
                }
            }
            val quotePrice = quotePrice(pool, solPriceUsd)
            val onChain = tokenAmt * tokenPriceUsd + if (quotePrice != null) quoteAmt * quotePrice else 0.0
            val quoteUsd = if (quotePrice != null) quoteAmt * quotePrice else null
            val feed = pool.reserveUsd ?: pool.dexLiquidityUsd
            val stale = feed != null && feed > 2.0 * onChain.coerceAtLeast(0.0000001)
            val trades = pool.tradesH24 ?: 0
            val dead = trades == 0 && onChain < LiquidityMath.DUST_USD
            val note = when {
                stale -> "stale feed value: feed $${fmt(feed)} vs on-chain $${fmt(onChain)}"
                dead -> "dead pool: no 24h trades and on-chain value under $50"
                else -> "on-chain $${fmt(onChain)}"
            }
            if (stale) ShieldLog.w("Pool $address ${pool.name}: $note")
            pool.copy(
                onChainUsd = onChain,
                onChainQuoteUsd = quoteUsd,
                onChainTokenAmount = tokenAmt,
                onChainQuoteAmount = quoteAmt,
                staleFeed = stale,
                dead = dead,
                note = note,
            )
        }
    }

    private suspend fun vaultsFor(pool: String, tokenMint: String, quoteMint: String?): List<VaultBalance> {
        val account = rpc.accountData(pool)
        if (account != null) {
            val known = knownVaults(account.first, account.second)
            if (known.size >= 2) {
                val parsed = rpc.tokenBalances(known)
                if (covers(parsed, tokenMint, quoteMint)) return parsed
            }
        }
        val owned = rpc.tokenAccountsByOwner(pool)
        val relevant = owned.filter { it.mint == tokenMint || it.mint == quoteMint }
        if (relevant.size == 2 && covers(relevant, tokenMint, quoteMint)) return relevant
        return emptyList()
    }

    private fun covers(vaults: List<VaultBalance>, tokenMint: String, quoteMint: String?): Boolean {
        val mints = vaults.map { it.mint }.toSet()
        if (tokenMint !in mints) return false
        if (quoteMint.isNullOrBlank()) return true
        return quoteMint in mints || LiquidityMath.SOL in mints
    }

    internal fun knownVaults(owner: String, raw: ByteArray): List<String> {
        fun pk(off: Int): String? {
            if (off + 32 > raw.size) return null
            return Base58.encode(raw.copyOfRange(off, off + 32))
        }
        fun pair(aOff: Int, bOff: Int): List<String> {
            val a = pk(aOff)
            val b = pk(bOff)
            return if (a != null && b != null) listOf(a, b) else emptyList()
        }
        return when (owner) {
            ORCA_WHIRLPOOL -> if (raw.size in 600..700) pair(133, 213) else emptyList()
            RAYDIUM_AMM -> if (raw.size == 752) pair(336, 368) else emptyList()
            RAYDIUM_CPMM -> if (raw.size >= 200) pair(72, 104) else emptyList()
            RAYDIUM_CLMM -> if (raw.size >= 201) pair(137, 169) else emptyList()
            METEORA_DAMM_V2 -> if (raw.size >= 296) pair(232, 264) else emptyList()
            METEORA_DLMM -> if (raw.size >= 216) pair(152, 184) else emptyList()
            METEORA_DYN -> if (raw.size >= 298) pair(234, 266) else emptyList()
            SolanaPda.PUMPSWAP_PROGRAM -> if (raw.size >= 203) pair(139, 171) else emptyList()
            else -> emptyList()
        }
    }

    companion object {
        const val ORCA_WHIRLPOOL = "whirLbMiicVdio4qvUfM5KAg6Ct8VwpYzGff3uctyCc"
        const val RAYDIUM_AMM = "675kPX9MHTjS2zt1qfr1NYHuzeLXfQM9H24wFSUt1Mp8"
        const val RAYDIUM_CPMM = "CPMMoo8L3F4NbTegBCKVNunggL7H1ZpdTHKxQB5qKP1C"
        const val RAYDIUM_CLMM = "CAMMCzo5YL8w4VFF8KVHrK22GGUsp5VTaW7grrKgrWqK"
        const val METEORA_DAMM_V2 = "cpamdpZCGKUy5JxQXB4dcpGPiikHawvSWAd6mEn1sGG"
        const val METEORA_DLMM = "LBUZKhRxPF3XUpBCjp4YzTKgLccjZhTSDM9YuVaPwxo"
        const val METEORA_DYN = "Eo7WjKq67rjJQSZxS6z3YkapzY3eMj6Xy8X5EQVn5UaB"
    }

    private fun quotePrice(pool: PoolView, solPriceUsd: Double?): Double? {
        val sym = pool.quoteSymbol?.uppercase()
        val mint = pool.quoteMint
        return when {
            mint == LiquidityMath.USDC || mint == LiquidityMath.USDT || sym == "USDC" || sym == "USDT" -> 1.0
            mint == LiquidityMath.SOL || sym == "SOL" || sym == "WSOL" -> solPriceUsd
            else -> null
        }
    }

    private fun fmt(v: Double?) = if (v == null) "?" else String.format(java.util.Locale.US, "%,.2f", v)
}
