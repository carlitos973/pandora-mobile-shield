package com.squeezecoin.pandorashield.notify

/** Reads notification extras without assuming the stored type. */
object NotificationExtras {
    fun text(value: Any?): String? = when (value) {
        null -> null
        is String -> value.takeIf { it.isNotBlank() }
        is CharSequence -> value.toString().takeIf { it.isNotBlank() }
        is Boolean, is Number -> null
        else -> null
    }

    fun flag(value: Any?): Boolean = value == true || (value as? String).equals("true", ignoreCase = true)

    @Suppress("DEPRECATION")
    fun raw(extras: android.os.Bundle?, key: String): Any? = extras?.get(key)
}
