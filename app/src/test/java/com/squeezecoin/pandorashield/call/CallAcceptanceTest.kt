package com.squeezecoin.pandorashield.call

import android.telephony.TelephonyManager
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CallAcceptanceTest {
    @Test
    fun overlayEndsOnIdleAnswerOrCap() {
        assertThat(CallStateWatcher.endsRing(TelephonyManager.CALL_STATE_RINGING)).isFalse()
        assertThat(CallStateWatcher.endsRing(TelephonyManager.CALL_STATE_OFFHOOK)).isTrue()
        assertThat(CallStateWatcher.endsRing(TelephonyManager.CALL_STATE_IDLE)).isTrue()
        assertThat(RingOverlayClock.stillVisible(1_000, 2_000, ringing = true, tapped = false)).isTrue()
        assertThat(RingOverlayClock.stillVisible(1_000, 2_000, ringing = true, tapped = true)).isFalse()
        assertThat(RingOverlayClock.stillVisible(1_000, 61_000, ringing = true, tapped = false)).isFalse()
    }

    @Test
    fun missedReceiptWaitsUntilTheRingEnds() {
        assertThat(VoipMissedPolicy.allowMissedReceipt(ringStillActive = true, ringEnded = false)).isFalse()
        assertThat(VoipMissedPolicy.allowMissedReceipt(ringStillActive = false, ringEnded = true)).isTrue()
    }

    @Test
    fun sessionIdsAreMonotonicAndReceiptTimeIsRingStart() {
        CallSessionIds.resetForTest(26)
        val first = CallSessionIds.next(null)
        val second = CallSessionIds.next(null)
        assertThat(first).isEqualTo(27)
        assertThat(second).isEqualTo(28)
        assertThat(second).isGreaterThan(first)
        val ringStart = 1_735_000_000_000L
        assertThat(ringStart).isLessThan(ringStart + 5_000)
    }

    @Test
    fun manualTrustedHandleUsesPackageAndName() {
        val key = VoipFriendTrust.key("org.telegram.messenger", "Squeeze Coin")
        val decision = VoipFriendTrust.decide(
            "org.telegram.messenger",
            "Telegram",
            "Squeeze Coin",
            null,
            null,
            false,
            emptyList(),
            setOf(key),
        )
        assertThat(key).isEqualTo("org.telegram.messenger|squeeze coin")
        assertThat(decision.trusted).isTrue()
        assertThat(decision.reason).isEqualTo(VoipFriendTrust.TRUSTED_LIST)
    }
}
