package com.squeezecoin.pandorashield.call

data class VoipCallNotice(
    val app: String,
    val caller: String,
    val number: String?,
    val incoming: Boolean,
    val packageName: String = "",
)

/**
 * Reads incoming-call notifications from apps whose calls never reach
 * CallScreeningService.
 */
object VoipCallParser {
    val PACKAGES = mapOf(
        "com.whatsapp" to "WhatsApp",
        "com.whatsapp.w4b" to "WhatsApp Business",
        "org.telegram.messenger" to "Telegram",
        "org.telegram.messenger.web" to "Telegram",
        "org.thunderdog.challegram" to "Telegram",
        "org.thoughtcrime.securesms" to "Signal",
        "com.google.android.apps.googlevoice" to "Google Voice",
        "com.facebook.orca" to "Messenger",
        "com.facebook.mlite" to "Messenger Lite",
        "com.discord" to "Discord",
        "com.skype.raider" to "Skype",
        "com.skype.m2" to "Skype",
        "com.viber.voip" to "Viber",
    )

    fun appName(packageName: String): String? =
        PACKAGES.entries.firstOrNull { packageName == it.key || packageName.startsWith("${it.key}.") }?.value

    fun isKnownPackage(packageName: String): Boolean = appName(packageName) != null

    fun parse(
        packageName: String,
        category: String?,
        title: String?,
        text: String?,
        subText: String? = null,
        callStyle: Boolean = false,
        callPerson: String? = null,
    ): VoipCallNotice? {
        val known = appName(packageName)
        val blob = listOfNotNull(callPerson, title, text, subText).joinToString(" ")
        if (CallStatusFilter.isStatusNotification(title, text, subText, callPerson)) return null
        if (looksMissed(blob) && !callStyle && !category.equals("call", true)) return null
        val incoming = category.equals("call", true) || callStyle || looksIncoming(blob)
        if (!incoming) return null
        if (known == null && !category.equals("call", true) && !callStyle) return null
        return notice(packageName, known ?: packageName, title, text, subText, callPerson)
    }

    fun fallback(
        packageName: String,
        title: String?,
        text: String?,
        subText: String? = null,
        callPerson: String? = null,
    ): VoipCallNotice {
        val app = appName(packageName) ?: packageName
        return notice(packageName, app, title, text, subText, callPerson)
    }

    fun isCallStyleTemplate(template: String?): Boolean {
        val value = template.orEmpty()
        return value.endsWith("CallStyle") || value.contains("CallStyle")
    }

    fun looksIncoming(text: String): Boolean {
        val t = text.lowercase()
        if (looksMissed(t)) return false
        return t.contains("incoming") ||
            t.contains("is calling") ||
            t.contains("calling you") ||
            t.contains("video call") ||
            t.contains("voice call") ||
            t.contains("ringing")
    }

    fun looksMissed(text: String): Boolean {
        val t = text.lowercase()
        return t.contains("missed call") ||
            t.contains("missed voice") ||
            t.contains("missed video") ||
            (t.contains("missed") && t.contains("call"))
    }

    fun stripCaller(raw: String?): String {
        var value = raw?.trim().orEmpty()
        if (value.isEmpty()) return ""
        val prefixes = listOf(
            "incoming video call from ",
            "incoming voice call from ",
            "incoming call from ",
            "incoming call: ",
            "call from ",
        )
        val suffixes = listOf(
            " is calling you",
            " is calling",
            " calling you",
            " is ringing",
        )
        var changed = true
        while (changed) {
            changed = false
            val lower = value.lowercase()
            for (prefix in prefixes) {
                if (lower.startsWith(prefix)) {
                    value = value.substring(prefix.length).trim()
                    changed = true
                    break
                }
            }
            val afterPrefix = value.lowercase()
            for (suffix in suffixes) {
                if (afterPrefix.endsWith(suffix)) {
                    value = value.substring(0, value.length - suffix.length).trim()
                    changed = true
                    break
                }
            }
        }
        return value.trim(' ', '·', '-', ':')
    }

    fun usableCaller(raw: String?): String? {
        val stripped = stripCaller(raw)
        if (stripped.isBlank()) return null
        if (com.squeezecoin.pandorashield.engine.CallRules.looksLikePhone(stripped)) return stripped
        if (VoipNameMatch.generic(stripped)) return null
        if (looksIncoming(stripped) || looksMissed(stripped) || CallStatusFilter.isStatusText(stripped)) return null
        return stripped
    }

    fun extractNumber(text: String): String? {
        val match = Regex("""\+?[0-9][0-9\-\s().]{6,}[0-9]""").find(text) ?: return null
        val digits = match.value.filter { it.isDigit() || it == '+' }
        return digits.takeIf { it.count { ch -> ch.isDigit() } >= 7 }
    }

    private fun notice(
        packageName: String,
        app: String,
        title: String?,
        text: String?,
        subText: String?,
        callPerson: String?,
    ): VoipCallNotice {
        val blob = listOfNotNull(callPerson, title, text, subText).joinToString(" ")
        val number = extractNumber(blob)
            ?: title?.takeIf { com.squeezecoin.pandorashield.engine.CallRules.looksLikePhone(it) }
                ?.let { com.squeezecoin.pandorashield.engine.CallRules.toE164Us(it) ?: it }
        val caller = usableCaller(callPerson)
            ?: usableCaller(title)
            ?: usableCaller(text)
            ?: usableCaller(subText)
            ?: number
            ?: "unknown"
        return VoipCallNotice(app, caller, number, true, packageName)
    }
}
