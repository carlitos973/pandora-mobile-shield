package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class LiquidityMathTest {
    @Test
    fun squeezeDexLiquidityIsAboutNineThousandNotFortyFive() {
        val dex = LiquidityMath.fromDex(SQUEEZE_DEX)
        assertThat(dex.tradableUsd!!).isWithin(50.0).of(9088.22)
        assertThat(dex.mainPoolUsd!!).isWithin(1.0).of(8736.9)
        assertThat(dex.activePools).isEqualTo(2)
    }

    @Test
    fun geckoFallbackExcludesBondingCurveGoldAndDust() {
        val gecko = LiquidityMath.fromGecko(SQUEEZE_GECKO)
        // Quote side is half of reserve for SOL/USDC pools at or above $50.
        // 8722.4363 + 353.2594 + 1638.3578 + 1074.159 + 566.6975 + 507.5935 + 79.7123 = 12942.216
        // half = 6471.108
        assertThat(gecko.tradableUsd!!).isWithin(1.0).of(6471.108)
        assertThat(gecko.tradableUsd!!).isLessThan(20_000.0)
        assertThat(gecko.bondingCurveUsd!!).isWithin(1.0).of(29297.1129)
        assertThat(gecko.activePools).isEqualTo(7)
        assertThat(gecko.totalPools).isEqualTo(20)
        val chosen = LiquidityMath.choose(LiquidityMath.fromDex(SQUEEZE_DEX), gecko)
        assertThat(chosen.tradableUsd!!).isWithin(50.0).of(9100.0)
        assertThat(chosen.source).isEqualTo("dexscreener")
        assertThat(chosen.bondingCurveUsd!!).isWithin(1.0).of(29297.1129)
        assertThat(chosen.totalPools).isEqualTo(20)
    }

    @Test
    fun priceFormatsAsDecimalNotScientific() {
        assertThat(LiquidityMath.formatPrice(0.00001770321559)).isEqualTo("$0.00001770")
        assertThat(LiquidityMath.formatPrice(0.00001770)).doesNotContain("E")
    }

    companion object {
        private fun dex(liq: Double, quote: String, dex: String = "meteora") = PoolView(
            dex = dex,
            name = "Squeeze / $quote",
            quoteSymbol = quote,
            quoteMint = null,
            reserveUsd = liq,
            quoteLiquidityUsd = null,
            dexLiquidityUsd = liq,
        )

        private fun gecko(reserve: Double, dex: String, name: String, quoteMint: String?) = PoolView(
            dex = dex,
            name = name,
            quoteSymbol = LiquidityMath.quoteSymbolFromName(name),
            quoteMint = quoteMint,
            reserveUsd = reserve,
            quoteLiquidityUsd = null,
            dexLiquidityUsd = null,
        )

        private const val SOL = "So11111111111111111111111111111111111111112"
        private const val USDC = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"

        val SQUEEZE_DEX = listOf(
            dex(8736.9, "SOL"),
            dex(351.32, "USDC"),
        )

        val SQUEEZE_GECKO = listOf(
            gecko(8722.4363, "meteora-damm-v2", "Squeeze / SOL", SOL),
            gecko(353.2594, "meteora-damm-v2", "Squeeze / USDC", USDC),
            gecko(29297.1129, "meteora-dbc", "Squeeze / SOL", SOL),
            gecko(3041.8297, "orca", "GOLD / Squeeze", "SqueezeMint"),
            gecko(1638.3578, "meteora", "Squeeze / SOL", SOL),
            gecko(1074.159, "orca", "Squeeze / SOL", SOL),
            gecko(566.6975, "meteora", "Squeeze / SOL", SOL),
            gecko(507.5935, "meteora", "Squeeze / SOL", SOL),
            gecko(79.7123, "meteora", "Squeeze / SOL", SOL),
            gecko(0.5159, "orca", "Squeeze / SOL", SOL),
            gecko(0.0619, "meteora-damm-v2", "Squeeze / SOL", SOL),
            gecko(0.0201, "meteora-damm-v2", "Squeeze / SOL", SOL),
            gecko(0.0189, "meteora-damm-v2", "Squeeze / SOL", SOL),
            gecko(0.0115, "meteora-damm-v2", "Squeeze / SOL", SOL),
            gecko(0.0014, "meteora-damm-v2", "Squeeze / SOL", SOL),
            gecko(0.0, "meteora-damm-v2", "Squeeze / SOL", SOL),
            gecko(0.0, "meteora-damm-v2", "Squeeze / SOL", SOL),
            gecko(0.0, "meteora-damm-v2", "Squeeze / SOL", SOL),
            gecko(0.0, "meteora-damm-v2", "poom / Squeeze", "SqueezeMint"),
            gecko(0.0, "meteora-damm-v2", "Squeeze / SOL", SOL),
        )
    }
}
