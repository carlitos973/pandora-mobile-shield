package com.squeezecoin.pandorashield.call

/** Pandora call alerts are one-shot. They never own the ringtone. */
object VoipAlertPolicy {
    const val TIMEOUT_MS = 60_000L
    const val ONLY_ALERT_ONCE = true
    const val ONGOING = false
    const val FULL_SCREEN_INTENT = false
    const val INSISTENT = false
    const val CATEGORY = "status"
}
