package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AccuracyGateTest {
    @Test
    fun liquidityDisagreementShowsLowerValueAndBothSources() {
        val (shown, check) = AccuracyGate.numeric(
            "liquidity",
            "DexScreener",
            9088.22,
            "GeckoTerminal",
            6471.11,
        ) { "$" + String.format(java.util.Locale.US, "%,.0f", it) }
        assertThat(check.status).isEqualTo("disagree")
        assertThat(shown!!).isWithin(0.01).of(6471.11)
        assertThat(check.note).contains("sources disagree")
        assertThat(check.valueA).contains("9,088")
        assertThat(check.valueB).contains("6,471")
    }

    @Test
    fun closeValuesAreConfirmed() {
        val (shown, check) = AccuracyGate.numeric("liquidity", "DexScreener", 9100.0, "GeckoTerminal", 9000.0)
        assertThat(check.status).isEqualTo("confirmed")
        assertThat(shown).isEqualTo(9100.0)
    }

    @Test
    fun oneSourceIsLabeledSingleSource() {
        val (shown, check) = AccuracyGate.numeric("holders", "GeckoTerminal", 1361.0, "RugCheck", null)
        assertThat(shown).isEqualTo(1361.0)
        assertThat(check.status).isEqualTo("single")
        assertThat(check.note).contains("single source")
    }

    @Test
    fun authorityDisagreementKeepsActive() {
        val (shown, check) = AccuracyGate.authority("mint authority", "Solana RPC", "no", "RugCheck", "yes")
        assertThat(shown).isEqualTo("yes")
        assertThat(check.status).isEqualTo("disagree")
        assertThat(check.valueA).isEqualTo("renounced")
        assertThat(check.valueB).isEqualTo("active")
    }

    @Test
    fun holderCountsThatDivergeAreNotShownAsConfirmed() {
        val (shown, check) = AccuracyGate.numeric("holders", "GeckoTerminal", 1361.0, "RugCheck", 4342.0)
        assertThat(check.status).isEqualTo("disagree")
        assertThat(shown).isEqualTo(1361.0)
    }
}
