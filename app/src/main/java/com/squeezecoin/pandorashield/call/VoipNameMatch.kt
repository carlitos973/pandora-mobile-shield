package com.squeezecoin.pandorashield.call

import com.squeezecoin.pandorashield.engine.CallRules

data class ContactNameRecord(
    val contactId: Long,
    val displayName: String,
    val numbers: List<String>,
)

data class VoipNameDecision(
    val inContacts: Boolean,
    val displayName: String?,
    val reason: String,
)

object VoipNameMatch {
    private val GENERIC = setOf(
        "unknown",
        "unknown caller",
        "incoming call",
        "incoming voice call",
        "incoming video call",
    )

    fun normalize(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val stripped = buildString {
            raw.codePoints().forEach { cp ->
                val type = Character.getType(cp)
                if (type == Character.FORMAT.toInt() || type == Character.NON_SPACING_MARK.toInt()) return@forEach
                if (isEmoji(cp)) return@forEach
                appendCodePoint(cp)
            }
        }
        return stripped.lowercase().replace(Regex("\\s+"), " ").trim()
    }

    fun generic(raw: String?): Boolean {
        val normalized = normalize(raw)
        if (normalized.isEmpty()) return true
        if (normalized in GENERIC) return true
        val visible = raw.orEmpty().filter { !it.isWhitespace() }
        return visible.isNotEmpty() && visible.all { isEmoji(it.code) || Character.getType(it) == Character.OTHER_SYMBOL.toInt() }
    }

    fun decide(
        caller: String?,
        notificationText: String?,
        contacts: List<ContactNameRecord>,
    ): VoipNameDecision {
        val cleaned = VoipCallParser.usableCaller(caller) ?: caller
        if (generic(cleaned)) {
            return VoipNameDecision(false, null, "Caller name is missing or generic.")
        }
        val key = normalize(cleaned)
        val hits = contacts.filter { normalize(it.displayName) == key }
        val ids = hits.map { it.contactId }.toSet()
        if (ids.isEmpty()) return VoipNameDecision(false, null, "No contact has that display name.")
        if (ids.size > 1) return VoipNameDecision(false, null, "More than one contact shares that display name.")
        val numbers = hits.flatMap { it.numbers }
        val rawNumber = notificationText?.let { VoipCallParser.extractNumber(it) }
        if (rawNumber != null && numbers.none { CallRules.numbersMatch(rawNumber, it) }) {
            return VoipNameDecision(false, null, "Notification number does not match that contact.")
        }
        return VoipNameDecision(true, hits.first().displayName, "Matched by display name only.")
    }

    private fun isEmoji(cp: Int): Boolean {
        return cp in 0x1F300..0x1FAFF ||
            cp in 0x1F600..0x1F64F ||
            cp in 0x2600..0x27BF ||
            cp in 0xFE00..0xFE0F ||
            cp == 0x200D ||
            cp == 0x20E3
    }
}
