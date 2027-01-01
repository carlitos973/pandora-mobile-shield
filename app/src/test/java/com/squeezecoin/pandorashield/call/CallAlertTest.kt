package com.squeezecoin.pandorashield.call

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CallAlertTest {
    @Test
    fun callAlertUsesOnlyTrustedOrNotTrusted() {
        assertThat(CallAlert.title(true)).isEqualTo("Trusted")
        assertThat(CallAlert.title(false)).isEqualTo("Not trusted")
        assertThat(CallAlert.body("Carlos", "+14155550100")).isEqualTo("Carlos")
        assertThat(CallAlert.body(null, "+14155550100")).isEqualTo("+14155550100")
        assertThat(CallAlert.title(false)).doesNotContain("TELECOM")
        assertThat(CallAlert.title(false)).doesNotContain("HOLD")
    }

    @Test
    fun voipAlertIsOneLineWithAppAndCaller() {
        assertThat(CallAlert.voipBody("WhatsApp", "Alex")).isEqualTo("WhatsApp · Alex")
        assertThat(CallAlert.IN_CONTACTS).isEqualTo("In contacts")
    }
}
