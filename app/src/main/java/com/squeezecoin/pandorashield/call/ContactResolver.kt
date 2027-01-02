package com.squeezecoin.pandorashield.call

import com.squeezecoin.pandorashield.engine.CallRules

data class ContactMatch(
    val matched: Boolean,
    val displayName: String?,
    val reason: String,
    val byNumber: Boolean,
)

object ContactResolver {
    const val BY_NUMBER = "Matched contact by number"
    const val BY_NAME = "Matched by display name only"
    const val NONE = "No contact match"

    fun resolve(
        caller: String?,
        number: String?,
        contacts: List<ContactNameRecord>,
        notificationText: String? = null,
    ): ContactMatch {
        val numberMatch = matchNumber(number ?: caller, contacts)
        if (numberMatch != null) {
            return ContactMatch(true, numberMatch, BY_NUMBER, true)
        }
        val nameSource = VoipCallParser.usableCaller(caller) ?: caller
        if (!CallRules.looksLikePhone(nameSource)) {
            val name = VoipNameMatch.decide(nameSource, notificationText ?: listOfNotNull(caller, number).joinToString(" "), contacts)
            if (name.inContacts) {
                return ContactMatch(true, name.displayName, BY_NAME, false)
            }
        }
        return ContactMatch(false, null, NONE, false)
    }

    fun matchNumber(raw: String?, contacts: List<ContactNameRecord>): String? {
        if (raw.isNullOrBlank()) return null
        val e164 = CallRules.toE164Us(raw) ?: raw
        val hits = contacts.filter { contact ->
            contact.numbers.any { stored ->
                CallRules.numbersMatch(e164, stored) ||
                    CallRules.numbersMatch(raw, stored) ||
                    (CallRules.toE164Us(stored) != null && CallRules.toE164Us(stored) == CallRules.toE164Us(e164))
            }
        }
        val ids = hits.map { it.contactId }.toSet()
        if (ids.isEmpty()) return null
        return hits.first().displayName
    }
}
