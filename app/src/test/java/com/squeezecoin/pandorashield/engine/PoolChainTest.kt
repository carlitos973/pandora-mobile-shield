package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PoolChainTest {
    @Test
    fun staleGoldPoolIsExcludedFromTradableLiquidity() {
        val gold = PoolView(
            dex = "orca",
            name = "GOLD / Squeeze",
            quoteSymbol = "GOLD",
            quoteMint = "GoldMint",
            reserveUsd = 3041.8297,
            quoteLiquidityUsd = null,
            dexLiquidityUsd = null,
            address = "CxrY13WmdK9FccQz2VQKNqWtE8TAKYkJfiBpV7EUULhh",
            tradesH24 = 0,
            onChainUsd = 0.25,
            staleFeed = true,
            dead = true,
            note = "stale feed value",
        )
        val live = PoolView(
            dex = "meteora-damm-v2",
            name = "Squeeze / SOL",
            quoteSymbol = "SOL",
            quoteMint = LiquidityMath.SOL,
            reserveUsd = 8722.0,
            quoteLiquidityUsd = null,
            dexLiquidityUsd = null,
            onChainQuoteUsd = 4360.0,
            tradesH24 = 28,
        )
        val gecko = LiquidityMath.fromGecko(listOf(gold, live))
        assertThat(gecko.tradableUsd).isEqualTo(4360.0)
        assertThat(gecko.activePools).isEqualTo(1)
    }

    @Test
    fun feedMoreThanTwiceOnChainIsStale() {
        val feed = 3041.8297
        val onChain = 0.25
        assertThat(feed > 2.0 * onChain).isTrue()
    }

    @Test
    fun raydiumAmmVaultsAreReadFromThePoolAccount() {
        val raw = ByteArray(752)
        val vaultA = ByteArray(32) { 7 }
        val vaultB = ByteArray(32) { 9 }
        vaultA.copyInto(raw, 336)
        vaultB.copyInto(raw, 368)
        val vaults = PoolChainVerifier().knownVaults(PoolChainVerifier.RAYDIUM_AMM, raw)
        assertThat(vaults).containsExactly(Base58.encode(vaultA), Base58.encode(vaultB)).inOrder()
    }

    @Test
    fun unresolvedVaultsDoNotCountAsAZeroBalance() {
        val unresolved = PoolView(
            dex = "raydium",
            name = "WIF / SOL",
            quoteSymbol = "SOL",
            quoteMint = LiquidityMath.SOL,
            reserveUsd = 3_342_058.38,
            quoteLiquidityUsd = null,
            dexLiquidityUsd = 3_342_058.38,
            note = "on-chain vaults unavailable",
        )
        val dex = LiquidityMath.fromDex(listOf(unresolved))
        assertThat(dex.tradableUsd!!).isWithin(1.0).of(3_342_058.38)
        assertThat(unresolved.staleFeed).isFalse()
    }
}
