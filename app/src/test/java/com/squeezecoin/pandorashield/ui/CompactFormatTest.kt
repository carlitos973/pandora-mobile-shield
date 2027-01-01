package com.squeezecoin.pandorashield.ui

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CompactFormatTest {
    @Test
    fun largeMarketNumbersStayInsideTheCard() {
        assertThat(compactUsd(8_038_271_098.0)).isEqualTo("$8.04B")
        assertThat(compactTokens(912_243_510_142_163.0)).isEqualTo("912.24T tokens")
        assertThat(compactUsd(9_105.0)).isEqualTo("$9,105")
    }
}
