package com.squeezecoin.pandorashield.notify

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class NotificationDedupeTest {
    @Test
    fun sameNotificationRepostKeepsTheSameKey() {
        val hash = NotificationDedupe.textHash("Alex", "Incoming voice call")
        val first = NotificationDedupe.key("com.whatsapp", "call", 7, hash)
        val again = NotificationDedupe.key("com.whatsapp", "call", 7, hash)
        assertThat(again).isEqualTo(first)
    }

    @Test
    fun changedTextIsANewKey() {
        val a = NotificationDedupe.key("com.whatsapp", null, 7, NotificationDedupe.textHash("Alex", "hello"))
        val b = NotificationDedupe.key("com.whatsapp", null, 7, NotificationDedupe.textHash("Alex", "hello again"))
        assertThat(a).isNotEqualTo(b)
    }
}
