package com.squeezecoin.pandorashield.call

/** Overlay stays up while the call is ringing, until tap, end, or the 60s cap. */
object RingOverlayClock {
    const val CAP_MS = 60_000L

    fun stillVisible(
        shownAtMs: Long,
        nowMs: Long,
        ringing: Boolean,
        tapped: Boolean,
        capMs: Long = CAP_MS,
    ): Boolean {
        if (tapped || !ringing) return false
        return nowMs - shownAtMs < capMs
    }
}
