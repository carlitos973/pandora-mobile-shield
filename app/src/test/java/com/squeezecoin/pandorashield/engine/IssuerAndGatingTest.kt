package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Test

class IssuerAndGatingTest {
    @Test
    fun issuerStablecoinDoesNotBlockForMintAndFreeze() = runBlocking {
        val vitals = confirmedVitals(LiquidityMath.USDC, mintAuth = "yes", freeze = "yes")
        val engine = PandoraEngine({ emptyList() }, { emptyList() }, vitalsClient = FixedVitals(vitals))
        val result = engine.scanMint(LiquidityMath.USDC, ScanKind.CA)
        assertThat(result.gate).isEqualTo(GateVerdict.ISSUER)
        assertThat(result.headline).isEqualTo("ISSUER-CONTROLLED STABLECOIN")
        assertThat(result.flags.any { it.code == "mint_authority" && it.text.contains("Circle") }).isTrue()
        assertThat(result.flags.none { it.level == "red" }).isTrue()
    }

    @Test
    fun unknownMintWithActiveAuthorityStillBlocks() = runBlocking {
        val mint = "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB264"
        val vitals = confirmedVitals(mint, mintAuth = "yes", freeze = "no")
        val engine = PandoraEngine({ emptyList() }, { emptyList() }, vitalsClient = FixedVitals(vitals))
        val result = engine.scanMint(mint, ScanKind.CA)
        assertThat(result.gate).isEqualTo(GateVerdict.BLOCK)
    }

    @Test
    fun unconfirmedSupplyDoesNotPassOrFinishTheReceipt() = runBlocking {
        val mint = "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB265"
        val vitals = confirmedVitals(mint, mintAuth = "no", freeze = "no")
            .copy(
                checks = confirmedVitals(mint, "no", "no").checks.map {
                    if (it.field == "supply" || it.field == "fdv") it.copy(status = "missing") else it
                },
            )
        val engine = PandoraEngine({ emptyList() }, { emptyList() }, vitalsClient = FixedVitals(vitals))
        val result = engine.scanMint(vitals.mint, ScanKind.CA)
        assertThat(result.gate).isNotEqualTo(GateVerdict.PASS)
        assertThat(result.checksComplete).isFalse()
        assertThat(result.headline).isEqualTo("CHECKING")
    }

    private fun confirmedVitals(mint: String, mintAuth: String, freeze: String) = TokenVitals(
        mint = mint,
        liquidityUsd = 50_000.0,
        priceUsd = 1.0,
        fdvUsd = 1_000_000.0,
        supply = "1000",
        mintAuthority = mintAuth,
        freezeAuthority = freeze,
        top10Pct = 10.0,
        source = "free-composite",
        checks = listOf(
            VitalCheck("liquidity", "confirmed", "50000", "on-chain vaults", "50000", note = "ok"),
            VitalCheck("price", "confirmed", "1", "Jupiter", "1", note = "ok"),
            VitalCheck("supply", "confirmed", "1000", "Solana RPC", "1000", note = "ok"),
            VitalCheck("fdv", "confirmed", "1000000", "RPC + Pool", "1000000", note = "ok"),
            VitalCheck("mint authority", "confirmed", mintAuth, "Solana RPC", mintAuth, note = "ok"),
            VitalCheck("freeze authority", "confirmed", freeze, "Solana RPC", freeze, note = "ok"),
            VitalCheck("top10", "confirmed", "10", "Solana RPC", "10", note = "ok"),
        ),
    )

    private class FixedVitals(private val vitals: TokenVitals) : TokenVitalsClient {
        override val name = "fixed"
        override val paid = false
        override suspend fun fetch(mint: String) = vitals
    }
}
