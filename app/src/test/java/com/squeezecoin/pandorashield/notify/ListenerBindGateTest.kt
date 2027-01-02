package com.squeezecoin.pandorashield.notify

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ListenerBindGateTest {
    @Test
    fun activeNotificationsOnBindAreSilentAndDedupedByKeyAndPostTime() {
        val key = "0|org.telegram.messenger|12|null|10123"
        val postTime = 1_704_067_200_000L
        assertThat(ListenerBindGate.silent(true, null, null, key, postTime)).isTrue()
        assertThat(ListenerBindGate.raiseAlert(true)).isFalse()
        assertThat(ListenerBindGate.storeCallRow(true)).isFalse()
        assertThat(NotificationDedupe.bindKey(key, postTime)).isEqualTo("bind|$key|$postTime")
        assertThat(ListenerBindGate.alreadyRecorded(seenLive = false, seenBind = true)).isTrue()
        assertThat(ListenerBindGate.alreadyRecorded(seenLive = true, seenBind = false)).isTrue()
        assertThat(
            ListenerBindGate.silent(
                fromActiveDump = false,
                seenKey = key,
                seenPostTime = postTime,
                key = key,
                postTime = postTime,
            ),
        ).isTrue()
        assertThat(
            ListenerBindGate.silent(
                fromActiveDump = false,
                seenKey = key,
                seenPostTime = postTime,
                key = key,
                postTime = postTime + 5_000,
            ),
        ).isFalse()
        assertThat(ListenerBindGate.raiseAlert(false)).isTrue()
        assertThat(ListenerBindGate.storeCallRow(false)).isTrue()
    }
}
