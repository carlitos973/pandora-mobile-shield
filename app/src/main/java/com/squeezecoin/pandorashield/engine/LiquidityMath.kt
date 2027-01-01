package com.squeezecoin.pandorashield.engine

data class PoolView(
    val dex: String,
    val name: String,
    val quoteSymbol: String?,
    val quoteMint: String?,
    val reserveUsd: Double?,
    val quoteLiquidityUsd: Double?,
    val dexLiquidityUsd: Double?,
    val address: String? = null,
    val tradesH24: Int? = null,
    val onChainUsd: Double? = null,
    val onChainQuoteUsd: Double? = null,
    val onChainTokenAmount: Double? = null,
    val onChainQuoteAmount: Double? = null,
    val staleFeed: Boolean = false,
    val dead: Boolean = false,
    val note: String? = null,
)

data class LiquidityBreakdown(
    val tradableUsd: Double?,
    val mainPoolUsd: Double?,
    val bondingCurveUsd: Double?,
    val activePools: Int,
    val totalPools: Int,
    val source: String,
)

object LiquidityMath {
    const val DUST_USD = 50.0

    val QUOTE_MINTS = setOf(
        "So11111111111111111111111111111111111111112",
        "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v",
        "Es9vMFrzaCERmJfrF4H2FYD4KCoNkY11McCe8BenwNYB",
    )
    const val SOL = "So11111111111111111111111111111111111111112"
    const val USDC = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"
    const val USDT = "Es9vMFrzaCERmJfrF4H2FYD4KCoNkY11McCe8BenwNYB"
    const val PYUSD = "2b1kV6DkPAnxd5ixfnxCpjxmKwqjjaYmCZfHsFu24GXo"
    val ISSUER_STABLECOINS = setOf(USDC, USDT, PYUSD)

    fun issuerName(mint: String): String? = when (mint) {
        USDC -> "Circle"
        USDT -> "Tether"
        PYUSD -> "Paxos"
        else -> null
    }
    const val STABLECOIN_TOP10 = "Not applicable · issuer stablecoin"
    val QUOTE_SYMBOLS = setOf("SOL", "WSOL", "USDC", "USDT")

    fun isBondingCurve(dex: String): Boolean {
        val d = dex.lowercase()
        return d.contains("dbc") ||
            d == "pump-fun" || d == "pumpfun" || d == "pump.fun" ||
            d.contains("launchlab") || d.contains("moonshot") || d.contains("boop")
    }

    fun isRealQuote(symbol: String?, mint: String?): Boolean {
        if (mint != null && mint in QUOTE_MINTS) return true
        val s = symbol?.uppercase()?.trim().orEmpty()
        return s in QUOTE_SYMBOLS
    }

    fun quoteSymbolFromName(name: String): String? {
        val parts = name.split("/").map { it.trim() }
        if (parts.size < 2) return null
        return parts.last()
    }

    /**
     * GeckoTerminal reserve_in_usd counts both sides, and the token side is
     * marked at the pool price. Tradable liquidity is the quote side only.
     */
    fun geckoQuoteSideUsd(pool: PoolView): Double? {
        pool.onChainQuoteUsd?.let { return it }
        pool.quoteLiquidityUsd?.let { return it }
        val reserve = pool.reserveUsd ?: return null
        return reserve / 2.0
    }

    fun fromDex(pools: List<PoolView>): LiquidityBreakdown {
        val bonding = pools.filter { isBondingCurve(it.dex) }.mapNotNull { it.dexLiquidityUsd ?: it.reserveUsd }
        val active = pools.filter { pool ->
            !pool.staleFeed && !pool.dead &&
                !isBondingCurve(pool.dex) &&
                isRealQuote(pool.quoteSymbol, pool.quoteMint) &&
                (pool.dexLiquidityUsd ?: pool.onChainUsd ?: 0.0) >= DUST_USD
        }
        val liqs = active.mapNotNull { it.dexLiquidityUsd ?: it.onChainQuoteUsd }
        return LiquidityBreakdown(
            tradableUsd = liqs.takeIf { it.isNotEmpty() }?.sum(),
            mainPoolUsd = liqs.maxOrNull(),
            bondingCurveUsd = bonding.takeIf { it.isNotEmpty() }?.sum(),
            activePools = active.size,
            totalPools = pools.size,
            source = "dexscreener",
        )
    }

    fun fromGecko(pools: List<PoolView>): LiquidityBreakdown {
        val bonding = pools.filter { isBondingCurve(it.dex) }.mapNotNull { it.reserveUsd }
        val active = pools.mapNotNull { pool ->
            if (pool.staleFeed || pool.dead) return@mapNotNull null
            if (isBondingCurve(pool.dex)) return@mapNotNull null
            if (!isRealQuote(pool.quoteSymbol ?: quoteSymbolFromName(pool.name), pool.quoteMint)) return@mapNotNull null
            val quote = geckoQuoteSideUsd(pool) ?: return@mapNotNull null
            val dustBasis = pool.onChainUsd ?: pool.reserveUsd ?: quote
            if (dustBasis < DUST_USD) return@mapNotNull null
            quote
        }
        return LiquidityBreakdown(
            tradableUsd = active.takeIf { it.isNotEmpty() }?.sum(),
            mainPoolUsd = active.maxOrNull(),
            bondingCurveUsd = bonding.takeIf { it.isNotEmpty() }?.sum(),
            activePools = active.size,
            totalPools = pools.size,
            source = "geckoterminal",
        )
    }

    fun choose(dex: LiquidityBreakdown?, gecko: LiquidityBreakdown?): LiquidityBreakdown {
        if (dex?.tradableUsd != null) {
            return dex.copy(
                bondingCurveUsd = dex.bondingCurveUsd ?: gecko?.bondingCurveUsd,
                totalPools = maxOf(dex.totalPools, gecko?.totalPools ?: 0),
            )
        }
        if (gecko?.tradableUsd != null) return gecko
        return dex ?: gecko ?: LiquidityBreakdown(null, null, null, 0, 0, "none")
    }

    fun formatPrice(price: Double): String {
        return if (kotlin.math.abs(price) >= 1.0) {
            "$" + String.format(java.util.Locale.US, "%,.4f", price)
        } else {
            "$" + String.format(java.util.Locale.US, "%.8f", price)
        }
    }
}
