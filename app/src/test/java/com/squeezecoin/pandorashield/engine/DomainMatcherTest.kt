package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class DomainMatcherTest {
    private val block = listOf("sowallet.app", "squeeze.airdrop15.click", "claim-yj.netlify.app")
    private val allow = listOf("phantom.app", "squeezecoinhq.com")

    @Test
    fun exactAndSubdomainBlock() {
        assertThat(DomainMatcher.match("sowallet.app", block, allow).blocked).isTrue()
        assertThat(DomainMatcher.match("www.sowallet.app", block, allow).blocked).isTrue()
        assertThat(DomainMatcher.match("login.sowallet.app", block, emptyList()).blocked).isTrue()
    }

    @Test
    fun allowListWinsOverBlock() {
        val m = DomainMatcher.match("phantom.app", listOf("phantom.app"), allow)
        assertThat(m.allowed).isTrue()
        assertThat(m.blocked).isFalse()
    }

    @Test
    fun unrelatedDomainIsClear() {
        val m = DomainMatcher.match("example.com", block, allow)
        assertThat(m.blocked).isFalse()
        assertThat(m.allowed).isFalse()
    }

    @Test
    fun suffixDoesNotMatchPartialLabel() {
        assertThat(DomainMatcher.matches("notsowallet.app", "sowallet.app")).isFalse()
        assertThat(DomainMatcher.matches("sowallet.app.evil.com", "sowallet.app")).isFalse()
    }

    @Test
    fun lookalikeHeuristicFlagsClaimOnAbuseTld() {
        val reason = DomainMatcher.heuristic("phantom-airdrop.claim.click")
        assertThat(reason).isNotNull()
    }
}
