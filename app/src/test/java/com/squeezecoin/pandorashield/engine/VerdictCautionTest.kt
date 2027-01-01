package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Test

class VerdictCautionTest {
    @Test
    fun unconfirmedLiquidityIsNotUsedForTheRedFlagRule() = runBlocking {
        val vitals = TokenVitals(
            mint = "AhrmfkzcCP6McHjmoXUZHR6iMSjktVTSWMLVd4KnSd9K",
            firstPoolAgeHours = 4000.0,
            liquidityUsd = 45_282.0,
            holdersCount = 48210,
            mintAuthority = "no",
            freezeAuthority = "no",
            developerHoldingPct = 3.2,
            checks = listOf(
                VitalCheck("liquidity", "disagree", "unconfirmed", "DexScreener", "hidden", "GeckoTerminal", "hidden", "unconfirmed"),
                VitalCheck("age hours", "confirmed", "4000", "GeckoTerminal", "4000", "DexScreener", "4000", "confirmed"),
                VitalCheck("mint authority", "confirmed", "no", "Solana RPC", "no", note = "on-chain"),
                VitalCheck("freeze authority", "confirmed", "no", "Solana RPC", "no", note = "on-chain"),
            ),
        )
        val engine = PandoraEngine({ emptyList() }, { emptyList() }, vitalsClient = MockVitalsClient(mapOf(vitals.mint to vitals)))
        val result = engine.scanMint(vitals.mint, ScanKind.SHARE)
        assertThat(result.flags.none { it.code == "thin_liquidity" }).isTrue()
        assertThat(result.flags.any { it.code == "liquidity_unconfirmed" }).isTrue()
        assertThat(result.gate).isNotEqualTo(GateVerdict.BLOCK)
    }

    @Test
    fun confirmedHealthyVitalsCanStillPass() = runBlocking {
        val vitals = TokenVitals(
            mint = "AhrmfkzcCP6McHjmoXUZHR6iMSjktVTSWMLVd4KnSd9K",
            firstPoolAgeHours = 4000.0,
            liquidityUsd = 1_820_000.0,
            holdersCount = 48210,
            mintAuthority = "no",
            freezeAuthority = "no",
            developerHoldingPct = 3.2,
            checks = listOf(
                VitalCheck("liquidity", "confirmed", "ok", "DexScreener", "ok", "GeckoTerminal", "ok", "confirmed"),
                VitalCheck("holders", "confirmed", "ok", "GeckoTerminal", "ok", "RugCheck", "ok", "confirmed"),
                VitalCheck("age hours", "confirmed", "ok", "GeckoTerminal", "ok", "DexScreener", "ok", "confirmed"),
                VitalCheck("mint authority", "confirmed", "no", "Solana RPC", "no", note = "on-chain"),
                VitalCheck("freeze authority", "confirmed", "no", "Solana RPC", "no", note = "on-chain"),
            ),
        )
        val engine = PandoraEngine({ emptyList() }, { emptyList() }, vitalsClient = MockVitalsClient(mapOf(vitals.mint to vitals)))
        val result = engine.scanMint(vitals.mint, ScanKind.SHARE)
        assertThat(result.gate).isEqualTo(GateVerdict.PASS)
    }
}
