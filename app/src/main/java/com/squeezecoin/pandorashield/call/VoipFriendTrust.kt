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
    const val PHONE_LOOKUP = "Matched contact by PhoneLookup"
    const val SYNCED_RAW = "Matched synced app contact"
    const val KNOWN_DM = "Known DM partner"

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
        phoneLookupName: String? = null,
        syncedContactName: String? = null,
        knownDmPartner: Boolean = false,
    ): FriendDecision {
        val name = caller.ifBlank { VoipCallParser.UNKNOWN_CALLER }
        if (packageName == "com.discord" && isDm && !VoipCallParser.weakCaller(name, app)) {
            return FriendDecision(true, name, DISCORD_DM, true)
        }
        if (KnownDmPartners.isChatApp(packageName)) {
            return chatAppDecision(
                packageName = packageName,
                app = app,
                name = name,
                number = number,
                personUri = personUri,
                contacts = contacts,
                trustedCallers = trustedCallers,
                phoneLookupName = phoneLookupName,
                syncedContactName = syncedContactName,
                knownDmPartner = knownDmPartner,
            )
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
        reason.contains(KNOWN_DM) -> "KNOWN DM"
        reason.contains(SYNCED_RAW) || reason.contains(PHONE_LOOKUP) -> "IN CONTACTS"
        else -> "IN CONTACTS"
    }

    private fun chatAppDecision(
        packageName: String,
        app: String,
        name: String,
        number: String?,
        personUri: String?,
        contacts: List<ContactNameRecord>,
        trustedCallers: Set<String>,
        phoneLookupName: String?,
        syncedContactName: String?,
        knownDmPartner: Boolean,
    ): FriendDecision {
        val lookup = phoneLookupName?.trim().orEmpty()
        if (lookup.isNotEmpty()) {
            return FriendDecision(true, lookup, PHONE_LOOKUP, true)
        }
        val uriPhone = phoneFromUri(personUri)
        val numberHit = ContactResolver.matchNumber(number ?: uriPhone, contacts)
        if (numberHit != null) {
            return FriendDecision(true, numberHit, PERSON_URI, true)
        }
        val synced = syncedContactName?.trim().orEmpty()
        if (synced.isNotEmpty()) {
            return FriendDecision(true, synced, SYNCED_RAW, true)
        }
        if (knownDmPartner && !VoipCallParser.weakCaller(name, app)) {
            return FriendDecision(true, name, KNOWN_DM, true)
        }
        if (isTrusted(packageName, name, trustedCallers)) {
            return FriendDecision(true, name, TRUSTED_LIST, true)
        }
        return FriendDecision(false, name, ContactResolver.NONE, false)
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
