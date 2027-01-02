package com.squeezecoin.pandorashield.notify

import android.os.Bundle
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NotificationExtrasTest {
    @Test
    fun booleanExtraIsNotReadAsText() {
        assertThat(NotificationExtras.text(true)).isNull()
        assertThat(NotificationExtras.text(false)).isNull()
        assertThat(NotificationExtras.text("https://squeezecoinhq.com")).isEqualTo("https://squeezecoinhq.com")
        assertThat(NotificationExtras.text(3)).isNull()
    }

    @Test
    fun keyActionPriorityBooleanDoesNotThrowDuringABurst() {
        val extras = Bundle()
        extras.putBoolean("key_action_priority", true)
        extras.putCharSequence("android.title", "Squeeze Coin")
        repeat(40) {
            val raw = NotificationExtras.raw(extras, "key_action_priority")
            assertThat(raw is Boolean).isTrue()
            assertThat(raw is CharSequence).isFalse()
            assertThat(NotificationExtras.text(raw)).isNull()
            assertThat(NotificationExtras.text(NotificationExtras.raw(extras, "android.title"))).isEqualTo("Squeeze Coin")
        }
    }
}
