package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CallRulesTest {
    @Test
    fun userBlocklistRejects() {
        val d = CallRules.decide(
            number = "+1 (415) 555-0100",
            verificationStatus = CallRules.VERIFICATION_PASSED,
            sdkInt = 34,
            userBlocklist = listOf("4155550100"),
            userAllowlist = emptyList(),
        )
        assertThat(d.gate).isEqualTo(GateVerdict.BLOCK)
        assertThat(d.action).isEqualTo(CallAction.REJECT)
    }

    @Test
    fun allowlistBeatsStirFailure() {
        val d = CallRules.decide(
            number = "4155550199",
            verificationStatus = CallRules.VERIFICATION_FAILED,
            sdkInt = 34,
            userBlocklist = emptyList(),
            userAllowlist = listOf("+14155550199"),
        )
        assertThat(d.action).isEqualTo(CallAction.ALLOW)
        assertThat(d.gate).isEqualTo(GateVerdict.PASS)
    }

    @Test
    fun stirFailedBlocksOnApi30Plus() {
        val d = CallRules.decide(
            number = "2025550144",
            verificationStatus = CallRules.VERIFICATION_FAILED,
            sdkInt = 30,
            userBlocklist = emptyList(),
            userAllowlist = emptyList(),
        )
        assertThat(d.gate).isEqualTo(GateVerdict.BLOCK)
        assertThat(d.reason).contains("STIR/SHAKEN")
    }

    @Test
    fun stirIgnoredBelowApi30() {
        val d = CallRules.decide(
            number = "2025550144",
            verificationStatus = CallRules.VERIFICATION_FAILED,
            sdkInt = 29,
            userBlocklist = emptyList(),
            userAllowlist = emptyList(),
        )
        assertThat(d.gate).isEqualTo(GateVerdict.PASS)
    }

    @Test
    fun wangiriPrefixHolds() {
        val d = CallRules.decide(
            number = "+23276123456",
            verificationStatus = null,
            sdkInt = 29,
            userBlocklist = emptyList(),
            userAllowlist = emptyList(),
        )
        assertThat(d.gate).isEqualTo(GateVerdict.HOLD)
    }

    @Test
    fun unknownCallerSilenced() {
        val d = CallRules.decide(
            number = null,
            verificationStatus = null,
            sdkInt = 29,
            userBlocklist = emptyList(),
            userAllowlist = emptyList(),
        )
        assertThat(d.action).isEqualTo(CallAction.SILENCE)
        assertThat(d.gate).isEqualTo(GateVerdict.HOLD)
    }

    @Test
    fun otpWarningMentionsLoginCode() {
        assertThat(CallRules.OTP_WARNING).contains("login code")
        assertThat(CallRules.OTP_WARNING).contains("SSN")
    }
}
