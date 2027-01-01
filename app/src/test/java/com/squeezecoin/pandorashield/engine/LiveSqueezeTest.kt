package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test

class LiveSqueezeTest {
    @Test
    fun squeezeVitalsPopulateFromFreeSources() = runBlocking {
        val vitals = CompositeVitalsClient().fetch(MINT)
        assumeTrue("network unavailable: ${vitals.gaps}", vitals.priceUsd != null || vitals.liquidityUsd != null)
        assertThat(vitals.symbol).isNotNull()
        assertThat(vitals.name).isNotNull()
        assertThat(vitals.liquidityUsd).isNotNull()
        assertThat(vitals.liquidityUsd!!).isGreaterThan(1_000.0)
        assertThat(vitals.liquidityUsd!!).isLessThan(20_000.0)
        if ((vitals.totalPoolCount ?: 0) >= 10) {
            assertThat(vitals.bondingCurveUsd ?: 0.0).isGreaterThan(1_000.0)
        }
        assertThat(vitals.poolCount).isNotNull()
        assertThat(vitals.firstPoolAgeHours).isNotNull()
        assertThat(vitals.priceUsd).isNotNull()
        assertThat(vitals.mintAuthority).isEqualTo("no")
        assertThat(vitals.freezeAuthority).isEqualTo("no")
        assertThat(vitals.holdersCount).isNotNull()
        assertThat(vitals.top10Pct).isNotNull()
        val engine = PandoraEngine({ emptyList() }, { emptyList() }, vitalsClient = CompositeVitalsClient())
        val result = engine.scanMint(MINT, ScanKind.SHARE)
        assertThat(result.headline).isNotEqualTo("NOT ENOUGH DATA")
        assertThat(result.vitals?.liquidityUsd).isNotNull()
    }

    companion object {
        const val MINT = "AmSLebuF5rPu1GeWswy9TV5baQtQzKVsGGrK5raEbunt"
    }
}
