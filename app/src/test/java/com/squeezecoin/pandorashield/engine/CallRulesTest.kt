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
        assertThat(d.gate).isEqualTo(GateVerdict.HOLD)
        assertThat(d.headline).isEqualTo("Not trusted")
    }

    @Test
    fun savedContactIsTrustedEvenWhenUnverified() {
        val d = CallRules.decide(
            number = "+1 415 555 0100",
            verificationStatus = CallRules.VERIFICATION_NOT_VERIFIED,
            sdkInt = 34,
            userBlocklist = emptyList(),
            userAllowlist = emptyList(),
            contacts = listOf("4155550100"),
        )
        assertThat(d.gate).isEqualTo(GateVerdict.PASS)
        assertThat(d.action).isEqualTo(CallAction.ALLOW)
        assertThat(CallRules.trusted(d)).isTrue()
    }

    @Test
    fun stirVerifiedCallerIsTrusted() {
        val d = CallRules.decide(
            number = "2025550188",
            verificationStatus = CallRules.VERIFICATION_PASSED,
            sdkInt = 34,
            userBlocklist = emptyList(),
            userAllowlist = emptyList(),
        )
        assertThat(d.gate).isEqualTo(GateVerdict.HOLD)
        assertThat(d.headline).isEqualTo("Not trusted")
        assertThat(d.action).isEqualTo(CallAction.ALLOW)
        assertThat(CallRules.trusted(d)).isFalse()
    }

    @Test
    fun unverifiedStrangerIsNotTrusted() {
        val d = CallRules.decide(
            number = "2025550177",
            verificationStatus = CallRules.VERIFICATION_NOT_VERIFIED,
            sdkInt = 34,
            userBlocklist = emptyList(),
            userAllowlist = emptyList(),
        )
        assertThat(d.gate).isEqualTo(GateVerdict.HOLD)
        assertThat(CallRules.trusted(d)).isFalse()
    }

    @Test
    fun scamListedContactStillBlocks() {
        val d = CallRules.decide(
            number = "4155550100",
            verificationStatus = CallRules.VERIFICATION_PASSED,
            sdkInt = 34,
            userBlocklist = listOf("4155550100"),
            userAllowlist = emptyList(),
            contacts = listOf("4155550100"),
        )
        assertThat(d.gate).isEqualTo(GateVerdict.BLOCK)
        assertThat(d.action).isEqualTo(CallAction.REJECT)
        assertThat(CallRules.trusted(d)).isFalse()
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
    fun savedContactMatchesE164AndNationalNumbers() {
        assertThat(CallRules.numbersMatch("+17542369166", "(754) 236-9166")).isTrue()
        assertThat(CallRules.numbersMatch("7542369166", "+1 754-236-9166")).isTrue()
        assertThat(CallRules.numbersMatch("17542369166", "7542369166")).isTrue()
        assertThat(CallRules.numbersMatch("+17542369166", "7542369999")).isFalse()
        val contact = com.squeezecoin.pandorashield.call.ContactNameRecord(
            contactId = 7,
            displayName = "Carlos Rivera",
            numbers = listOf("(754) 236-9166"),
        )
        val match = com.squeezecoin.pandorashield.call.ContactResolver.resolve(
            caller = "+17542369166",
            number = "+17542369166",
            contacts = listOf(contact),
        )
        assertThat(match.matched).isTrue()
        assertThat(match.displayName).isEqualTo("Carlos Rivera")
        assertThat(match.byNumber).isTrue()
    }

    @Test
    fun otpWarningMentionsLoginCode() {
        assertThat(CallRules.OTP_WARNING).contains("login code")
        assertThat(CallRules.OTP_WARNING).contains("SSN")
    }
}
