package com.squeezecoin.pandorashield.call

/**
 * Ends a VoIP ring on the first real stop signal. A stale CallStyle
 * notification that stays posted after hangup does not keep the ring alive.
 */
object VoipRingLifecycle {
    const val FLAG_INSISTENT = 0x00000004
    const val CAP_MS = 60_000L

    const val REMOVED = "notification-removed"
    const val UPDATED = "notification-updated-non-ringing"
    const val AUDIO = "audio-ring-stopped"
    const val CAP = "hard-cap"
    const val ANSWERED = "answered"

    data class Shape(
        val callStyle: Boolean = false,
        val fullScreen: Boolean = false,
        val flags: Int = 0,
        val title: String? = null,
        val text: String? = null,
        val hasAnswerIntent: Boolean = false,
        val hasDeclineIntent: Boolean = false,
        val showChronometer: Boolean = false,
        val category: String? = null,
    )

    fun insistent(flags: Int): Boolean = flags and FLAG_INSISTENT != 0

    fun endedText(title: String?, text: String?): Boolean {
        val blob = listOfNotNull(title, text).joinToString(" ").lowercase()
        if (blob.isBlank()) return false
        return VoipCallParser.looksMissed(blob) ||
            blob.contains("call ended") ||
            blob.contains("call declined") ||
            blob.contains("declined call") ||
            blob.contains("cancelled call") ||
            blob.contains("canceled call")
    }

    fun isRinging(shape: Shape): Boolean {
        if (shape.showChronometer) return false
        if (endedText(shape.title, shape.text)) return false
        return shape.callStyle ||
            shape.fullScreen ||
            shape.hasAnswerIntent ||
            shape.hasDeclineIntent ||
            shape.category.equals("call", true)
    }

    /** Reason the posted notification is no longer a live ring, or null if it still is. */
    fun updateEndReason(previous: Shape?, current: Shape): String? {
        if (current.showChronometer) return ANSWERED
        if (!isRinging(current)) {
            if (previous == null || isRinging(previous)) return UPDATED
        }
        if (previous != null && isRinging(previous)) {
            if (previous.fullScreen && !current.fullScreen) return UPDATED
            if (insistent(previous.flags) && !insistent(current.flags)) return UPDATED
            if (!endedText(previous.title, previous.text) && endedText(current.title, current.text)) return UPDATED
        }
        return null
    }

    fun firstEnd(vararg reasons: String?): String? = reasons.firstOrNull { !it.isNullOrBlank() }
}
