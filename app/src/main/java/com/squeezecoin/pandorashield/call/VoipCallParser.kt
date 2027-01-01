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
        "org.thoughtcrime.securesms" to "Signal",
        "com.google.android.apps.googlevoice" to "Google Voice",
        "com.facebook.orca" to "Messenger",
        "com.facebook.mlite" to "Messenger Lite",
        "com.discord" to "Discord",
        "com.skype.raider" to "Skype",
        "com.skype.m2" to "Skype",
        "com.viber.voip" to "Viber",
    )

    fun parse(
        packageName: String,
        category: String?,
        title: String?,
        text: String?,
        subText: String? = null,
        callStyle: Boolean = false,
        callPerson: String? = null,
    ): VoipCallNotice? {
        val known = PACKAGES.entries.firstOrNull { packageName == it.key || packageName.startsWith("${it.key}.") }?.value
        val blob = listOfNotNull(callPerson, title, text, subText).joinToString(" ")
        val incoming = category.equals("call", true) || callStyle || looksIncoming(blob) ||
            (known != null && category.equals("call", true))
        if (!incoming) return null
        if (known == null && !category.equals("call", true) && !callStyle) return null
        val app = known ?: packageName
        val number = extractNumber(blob) ?: title?.takeIf { com.squeezecoin.pandorashield.engine.CallRules.looksLikePhone(it) }
            ?.let { com.squeezecoin.pandorashield.engine.CallRules.toE164Us(it) ?: it }
        val caller = callPerson?.trim()?.takeIf { it.isNotBlank() && !looksIncoming(it) }
            ?: title?.trim()?.takeIf { it.isNotBlank() && !looksIncoming(it) }
            ?: number
            ?: "unknown"
        return VoipCallNotice(app, caller, number, true, packageName)
    }

    fun isCallStyleTemplate(template: String?): Boolean {
        val value = template.orEmpty()
        return value.endsWith("CallStyle") || value.contains("CallStyle")
    }

    fun looksIncoming(text: String): Boolean {
        val t = text.lowercase()
        return t.contains("incoming") ||
            t.contains("is calling") ||
            t.contains("calling you") ||
            t.contains("video call") ||
            t.contains("voice call") ||
            t.contains("ringing")
    }

    fun extractNumber(text: String): String? {
        val match = Regex("""\+?[0-9][0-9\-\s().]{6,}[0-9]""").find(text) ?: return null
        val digits = match.value.filter { it.isDigit() || it == '+' }
        return digits.takeIf { it.count { ch -> ch.isDigit() } >= 7 }
    }
}
