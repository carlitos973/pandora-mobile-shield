package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class VerdictMapperTest {
    @Test
    fun mapsPandoraLanguageToGate() {
        assertThat(VerdictMapper.gateFromPandora("HIGH RISK")).isEqualTo(GateVerdict.BLOCK)
        assertThat(VerdictMapper.gateFromPandora("HIGH_RISK")).isEqualTo(GateVerdict.BLOCK)
        assertThat(VerdictMapper.gateFromPandora("CLEAN")).isEqualTo(GateVerdict.PASS)
        assertThat(VerdictMapper.gateFromPandora("NO RED FLAGS FOUND")).isEqualTo(GateVerdict.PASS)
        assertThat(VerdictMapper.gateFromPandora("WATCH")).isEqualTo(GateVerdict.HOLD)
        assertThat(VerdictMapper.gateFromPandora("CAUTION")).isEqualTo(GateVerdict.HOLD)
        assertThat(VerdictMapper.gateFromPandora("INSUFFICIENT EVIDENCE")).isEqualTo(GateVerdict.INCOMPLETE)
        assertThat(VerdictMapper.gateFromPandora("NOT ENOUGH DATA")).isEqualTo(GateVerdict.INCOMPLETE)
        assertThat(VerdictMapper.gateFromPandora("INCOMPLETE")).isEqualTo(GateVerdict.INCOMPLETE)
        assertThat(VerdictMapper.gateFromPandora("WALLET_DRAINER")).isEqualTo(GateVerdict.BLOCK)
    }

    @Test
    fun receiptHeadlinesStayCompatible() {
        assertThat(VerdictMapper.pandoraFromGate(GateVerdict.BLOCK)).isEqualTo("HIGH RISK")
        assertThat(VerdictMapper.pandoraFromGate(GateVerdict.HOLD)).isEqualTo("WATCH")
        assertThat(VerdictMapper.pandoraFromGate(GateVerdict.PASS)).isEqualTo("CLEAN")
        assertThat(VerdictMapper.headline(GateVerdict.PASS)).isEqualTo("NO RED FLAGS FOUND")
    }

    @Test
    fun tokenRulesMatchPandoraThresholds() {
        val fresh = TokenVitals(
            mint = "KrrnQTbpJhhgrNks2rGwpDoDFyGBHzCpvUnh3JjdSUuH",
            firstPoolAgeHours = 0.63,
            liquidityUsd = 3240.5,
            developerHoldingPct = 31.2,
            holdersCount = 143,
        )
        val flags = TokenRules.flags(fresh)
        assertThat(flags.map { it.code }).containsAtLeast("very_new", "thin_liquidity", "dev_holding")
        val (level, gate) = VerdictMapper.tokenLevel(flags, 0)
        assertThat(level).isEqualTo("HIGH RISK")
        assertThat(gate).isEqualTo(GateVerdict.BLOCK)
    }

    @Test
    fun establishedTokenHasNoRedOrAmber() {
        val v = TokenVitals(
            mint = "AhrmfkzcCP6McHjmoXUZHR6iMSjktVTSWMLVd4KnSd9K",
            firstPoolAgeHours = 4000.0,
            liquidityUsd = 1_820_000.0,
            developerHoldingPct = 3.2,
            holdersCount = 48210,
            mintAuthority = "no",
            freezeAuthority = "no",
            top10Pct = 78.4,
        )
        val flags = TokenRules.flags(v)
        assertThat(flags.filter { it.level == "red" || it.level == "amber" }).isEmpty()
    }

    @Test
    fun concentrationNeverFlags() {
        val v = TokenVitals(mint = "x", firstPoolAgeHours = 100.0, liquidityUsd = 50_000.0, top10Pct = 99.0, holdersCount = 5000)
        assertThat(TokenRules.flags(v)).isEmpty()
    }

    @Test
    fun postingPatternClustersAreNotDisplayed() {
        val flags = TokenRules.engineFlags(EngineTrace(true, "file", clusters = listOf("SERIAL_PROMOTER_RING", "SYBIL_RING")))
        assertThat(flags.none { it.level == "red" }).isTrue()
    }
}
