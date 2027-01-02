package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class Token2022Test {
    @Test
    fun permanentDelegateIsRedAndFeeHookAndFrozenAreAmber() {
        val flags = TokenRules.flags(
            TokenVitals(
                mint = "Mint111",
                tokenExtensions = listOf("permanentDelegate", "transferFeeConfig", "transferHook", "defaultAccountState"),
                defaultFrozen = true,
            ),
        )
        assertThat(flags.any { it.code == "permanent_delegate" && it.level == "red" }).isTrue()
        assertThat(flags.any { it.code == "transfer_fee" && it.level == "amber" }).isTrue()
        assertThat(flags.any { it.code == "transfer_hook" && it.level == "amber" }).isTrue()
        assertThat(flags.any { it.code == "default_frozen" && it.level == "amber" }).isTrue()
    }
}
