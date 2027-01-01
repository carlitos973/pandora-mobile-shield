package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SolanaPdaTest {
    @Test
    fun squeezeMetadataPdaMatchesChain() {
        assertThat(SolanaPda.metadata("AmSLebuF5rPu1GeWswy9TV5baQtQzKVsGGrK5raEbunt"))
            .isEqualTo("9XGqkbLbtiVoqCo8sxFTU7KdCDmr57y9TphyaBK2ELmh")
    }
}
