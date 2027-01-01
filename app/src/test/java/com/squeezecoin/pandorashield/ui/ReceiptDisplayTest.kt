package com.squeezecoin.pandorashield.ui

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ReceiptDisplayTest {
    @Test
    fun receiptHashSplitsIntoTwoEvenLines() {
        val hash = "2a9175f6fc5a61e0f853c0039ebc4b11cc993a07ab8f2904575178f973f32dd6"
        val (line1, line2) = receiptHashLines(hash)
        assertThat(line1).isEqualTo("2a9175f6fc5a61e0f853c0039ebc4b11")
        assertThat(line2).isEqualTo("cc993a07ab8f2904575178f973f32dd6")
        assertThat(line1).hasLength(32)
        assertThat(line2).hasLength(32)
    }

    @Test
    fun compoundVitalKeepsAmountOnTheFirstLine() {
        val (primary, detail) = splitVitalValue("$8,823 · meteora · SjMB…tLjj")
        assertThat(primary).isEqualTo("$8,823")
        assertThat(detail).isEqualTo("meteora · SjMB…tLjj")
        assertThat(splitVitalValue("$0.00001234").second).isNull()
    }
}
