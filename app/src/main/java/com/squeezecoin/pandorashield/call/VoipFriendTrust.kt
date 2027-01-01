package com.squeezecoin.pandorashield.call

import com.squeezecoin.pandorashield.engine.CallRules

data class FriendDecision(
    val trusted: Boolean,
    val displayName: String,
    val reason: String,
    val friendBody: Boolean,
)

/**
 * VoIP friends and phone contacts alert as Trusted.
 * WhatsApp shows a saved contact name; a bare number is trusted only when it matches a phone contact.
 */
object VoipFriendTrust {
    const val DISCORD_DM = "Discord friend (DM call rang)"
    const val TRUSTED_LIST = "Trusted caller"
    const val WHATSAPP_NAME = "Saved WhatsApp contact name"
    const val PERSON_URI = "Matched contact by Person URI"

    fun decide(
        packageName: String,
        app: String,
        caller: String,
        number: String?,
        personUri: String?,
        isDm: Boolean,
        contacts: List<ContactNameRecord>,
        trustedCallers: Set<String>,
        notificationText: String? = null,
    ): FriendDecision {
        val name = caller.ifBlank { VoipCallParser.UNKNOWN_CALLER }
        if (packageName == "com.discord" && isDm && !VoipCallParser.weakCaller(name, app)) {
            return FriendDecision(true, name, DISCORD_DM, true)
        }
        val uriPhone = phoneFromUri(personUri)
        val numberHit = ContactResolver.matchNumber(number ?: uriPhone ?: name.takeIf { CallRules.looksLikePhone(it) }, contacts)
        if (numberHit != null) {
            return FriendDecision(true, numberHit, ContactResolver.BY_NUMBER, true)
        }
        if (!CallRules.looksLikePhone(name)) {
            val byName = VoipNameMatch.decide(name, notificationText ?: name, contacts)
            if (byName.inContacts) {
                return FriendDecision(true, byName.displayName ?: name, ContactResolver.BY_NAME, true)
            }
        }
        if (isTrusted(packageName, name, trustedCallers)) {
            return FriendDecision(true, name, TRUSTED_LIST, true)
        }
        if (isWhatsApp(packageName) && !CallRules.looksLikePhone(name) && !VoipCallParser.weakCaller(name, app)) {
            return FriendDecision(true, name, WHATSAPP_NAME, true)
        }
        if (uriPhone != null && ContactResolver.matchNumber(uriPhone, contacts) != null) {
            val hit = ContactResolver.matchNumber(uriPhone, contacts)!!
            return FriendDecision(true, hit, PERSON_URI, true)
        }
        return FriendDecision(false, name, ContactResolver.NONE, false)
    }

    fun key(packageName: String, name: String): String =
        packageName.trim() + "|" + VoipNameMatch.normalize(name)

    fun isTrusted(packageName: String, name: String, trusted: Set<String>): Boolean =
        trusted.contains(key(packageName, name))

    fun scopeLabel(reason: String): String = when {
        reason.contains(DISCORD_DM) || reason.contains("Discord friend") -> "DISCORD FRIEND"
        reason.contains(TRUSTED_LIST) -> "TRUSTED LIST"
        reason.contains("Matched by display name") || reason.contains(WHATSAPP_NAME) -> "NAME MATCH"
        else -> "IN CONTACTS"
    }

    fun friendBody(app: String, name: String): String = "$app friend · $name"

    fun missedFriendBody(app: String, name: String): String = "$app missed call · $name · Trusted"

    private fun isWhatsApp(packageName: String): Boolean =
        packageName == "com.whatsapp" || packageName.startsWith("com.whatsapp.")

    private fun phoneFromUri(uri: String?): String? {
        val value = uri?.trim().orEmpty()
        if (value.startsWith("tel:")) return value.removePrefix("tel:")
        return null
    }
}
