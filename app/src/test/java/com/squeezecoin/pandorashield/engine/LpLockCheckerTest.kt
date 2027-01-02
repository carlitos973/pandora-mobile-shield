package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class LpLockCheckerTest {
    @Test
    fun incineratorBranchUsesBurnedShareWithoutARedundantSupplyCheck() {
        assertThat(LpLockChecker.incineratorPercent(5.0, 95.0)).isEqualTo(95.0)
        assertThat(LpLockChecker.incineratorPercent(50.0, 10.0)).isEqualTo(16.666666666666664)
        assertThat(LpLockChecker.incineratorPercent(100.0, null)).isNull()
        assertThat(LpLockChecker.incineratorPercent(100.0, 0.0)).isNull()
    }
}
