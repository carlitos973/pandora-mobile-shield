package com.squeezecoin.pandorashield.call

/**
 * Ongoing caller-ID and spam-protection banners are not incoming callers.
 */
object CallStatusFilter {
    private val EXACT = setOf(
        "caller id",
        "caller id active",
        "caller-id",
        "caller-id active",
        "ongoing call",
        "call in progress",
        "ongoing voice call",
        "ongoing video call",
        "spam protection",
        "spam protection active",
        "spam protection is on",
        "caller id and spam",
        "caller id & spam",
    )

    fun isStatusText(raw: String?): Boolean {
        val normalized = normalize(raw)
        if (normalized.isEmpty()) return false
        if (normalized in EXACT) return true
        if (normalized == "caller id active" || normalized.startsWith("caller id active")) return true
        if (normalized.contains("caller id active") || normalized.contains("caller-id active")) return true
        if (normalized == "ongoing call" || normalized.startsWith("ongoing call")) return true
        if (normalized.contains("call in progress")) return true
        if (normalized.contains("spam protection") || normalized.contains("spam-protection")) return true
        return false
    }

    fun isStatusNotification(
        title: String?,
        text: String? = null,
        subText: String? = null,
        caller: String? = null,
    ): Boolean {
        val fields = listOf(title, text, subText, caller)
        if (fields.any { isStatusText(it) }) {
            val callerUsable = VoipCallParser.usableCaller(caller) ?: VoipCallParser.usableCaller(title)
            val callerIsStatus = callerUsable == null || isStatusText(callerUsable) || isStatusText(title)
            if (callerIsStatus) return true
            if (isStatusText(title) && VoipCallParser.usableCaller(text) == null) return true
        }
        return isStatusText(title) && isStatusText(text ?: title)
    }

    fun isStatusCallRow(subject: String?, reason: String? = null, headline: String? = null): Boolean =
        isStatusText(subject) || isStatusText(headline) || isStatusText(reason?.substringBefore('.'))

    private fun normalize(raw: String?): String =
        raw.orEmpty().lowercase().replace(Regex("\\s+"), " ").trim()
}
