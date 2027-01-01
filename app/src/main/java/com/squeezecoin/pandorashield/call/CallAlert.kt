package com.squeezecoin.pandorashield.call

/** Lock-screen call alert copy. Explanation stays in the app. */
object CallAlert {
    const val TRUSTED = "Trusted"
    const val NOT_TRUSTED = "Not trusted"
    const val IN_CONTACTS = "In contacts"

    fun title(trusted: Boolean): String = if (trusted) TRUSTED else NOT_TRUSTED

    fun body(contactName: String?, number: String?): String {
        val name = contactName?.trim().orEmpty()
        if (name.isNotEmpty()) return name
        val digits = number?.trim().orEmpty()
        return digits.ifEmpty { "Unknown" }
    }

    fun voipTitle(missed: Boolean, inContacts: Boolean, app: String): String = when {
        inContacts -> TRUSTED
        missed -> "$app missed call"
        else -> NOT_TRUSTED
    }

    fun missedLabel(app: String, caller: String): String {
        val name = caller.trim().ifEmpty { "Unknown caller" }
        return "${app.trim().ifEmpty { "App" }} missed call · $name"
    }

    fun voipBody(app: String, caller: String): String {
        val trimmed = caller.trim()
        val who = if (trimmed.isEmpty() || trimmed.equals("unknown", true)) "Unknown caller" else trimmed
        val source = app.trim().ifEmpty { "App" }
        return "$source · $who"
    }

    fun scopedBody(badge: String, scope: String?, app: String, caller: String, missed: Boolean, friend: Boolean): String {
        val core = if (friend) friendBody(app, caller, missed) else voipBody(app, caller)
        return listOfNotNull(badge, scope, core).joinToString(" · ")
    }

    fun friendBody(app: String, caller: String, missed: Boolean): String {
        val name = caller.trim().ifEmpty { "Unknown caller" }
        return if (missed) VoipFriendTrust.missedFriendBody(app, name) else VoipFriendTrust.friendBody(app, name)
    }
}
