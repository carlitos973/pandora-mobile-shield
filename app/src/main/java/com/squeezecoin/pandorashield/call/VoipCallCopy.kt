package com.squeezecoin.pandorashield.call

/** Receipt copy for app calls. A present caller name is never described as withheld caller ID. */
object VoipCallCopy {
    fun reason(
        app: String,
        caller: String,
        number: String?,
        matched: Boolean,
        matchReason: String,
        nameCaveat: String = "",
    ): String {
        val named = caller.isNotBlank() &&
            !VoipCallParser.weakCaller(caller, app) &&
            !com.squeezecoin.pandorashield.engine.CallRules.looksLikePhone(caller)
        if (named && !matched) {
            return "$app call from $caller. Not in your contacts."
        }
        return buildString {
            append("$app call from $caller")
            if (!number.isNullOrBlank()) append(" ($number)")
            append(". ")
            append(matchReason)
            append(".")
            if (nameCaveat.isNotBlank()) append(nameCaveat)
        }
    }

    fun decisionNumber(caller: String, number: String?, app: String): String? {
        if (!number.isNullOrBlank()) return number
        if (com.squeezecoin.pandorashield.engine.CallRules.looksLikePhone(caller)) return caller
        if (!VoipCallParser.weakCaller(caller, app)) return null
        return "unknown"
    }
}
