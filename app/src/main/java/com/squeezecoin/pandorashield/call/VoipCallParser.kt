package com.squeezecoin.pandorashield.call

data class VoipCallNotice(
    val app: String,
    val caller: String,
    val number: String?,
    val incoming: Boolean,
    val packageName: String = "",
    val missed: Boolean = false,
)

data class VoipNotificationFacts(
    val packageName: String,
    val channelId: String? = null,
    val category: String? = null,
    val template: String? = null,
    val flags: Int = 0,
    val title: String? = null,
    val text: String? = null,
    val subText: String? = null,
    val callPerson: String? = null,
    val people: List<String> = emptyList(),
    val remoteText: String? = null,
    val shortcutLabel: String? = null,
    val hasFullScreenIntent: Boolean = false,
    val ticker: String? = null,
    val messagingTexts: List<String> = emptyList(),
    val callStyle: Boolean = false,
    val ongoing: Boolean = false,
)

data class VoipParseDecision(
    val notice: VoipCallNotice?,
    val reason: String,
)

/**
 * Reads incoming-call notifications from apps whose calls never reach
 * CallScreeningService. System dialer packages are excluded.
 */
object VoipCallParser {
    const val UNKNOWN_CALLER = "Unknown caller"
    const val FLAG_ONGOING_EVENT = 0x00000002

    val PACKAGES = mapOf(
        "com.whatsapp" to "WhatsApp",
        "com.whatsapp.w4b" to "WhatsApp Business",
        "org.telegram.messenger" to "Telegram",
        "org.telegram.messenger.web" to "Telegram",
        "org.thunderdog.challegram" to "Telegram",
        "tw.nekomimi.nekogram" to "Telegram",
        "org.thoughtcrime.securesms" to "Signal",
        "com.google.android.apps.googlevoice" to "Google Voice",
        "com.facebook.orca" to "Messenger",
        "com.facebook.mlite" to "Messenger Lite",
        "com.discord" to "Discord",
        "chat.simplex.app" to "SimpleX",
        "com.skype.raider" to "Skype",
        "com.skype.m2" to "Skype",
        "com.viber.voip" to "Viber",
    )

    private val DIALER_EXACT = setOf(
        "com.android.dialer",
        "com.google.android.dialer",
        "com.android.server.telecom",
        "com.android.phone",
        "com.android.incallui",
        "com.samsung.android.incallui",
        "com.samsung.android.dialer",
        "com.samsung.android.app.telephonyui",
        "com.motorola.dialer",
        "com.motorola.incallui",
    )

    fun appName(packageName: String): String? =
        PACKAGES.entries.firstOrNull { packageName == it.key || packageName.startsWith("${it.key}.") }?.value

    fun isKnownPackage(packageName: String): Boolean = appName(packageName) != null

    fun isSystemDialer(packageName: String): Boolean {
        val pkg = packageName.lowercase()
        if (pkg in DIALER_EXACT) return true
        if (pkg.contains("dialer") || pkg.endsWith(".incallui") || pkg.contains("incallui")) return true
        if (pkg.startsWith("com.motorola.") && (pkg.contains("dialer") || pkg.contains("incall"))) return true
        return false
    }

    fun parse(
        packageName: String,
        category: String?,
        title: String?,
        text: String?,
        subText: String? = null,
        callStyle: Boolean = false,
        callPerson: String? = null,
    ): VoipCallNotice? = decide(
        VoipNotificationFacts(
            packageName = packageName,
            category = category,
            title = title,
            text = text,
            subText = subText,
            callStyle = callStyle,
            callPerson = callPerson,
        ),
    ).notice

    fun decide(facts: VoipNotificationFacts): VoipParseDecision {
        if (isSystemDialer(facts.packageName)) {
            return VoipParseDecision(null, "system dialer excluded")
        }
        val known = appName(facts.packageName)
        val callStyle = facts.callStyle || isCallStyleTemplate(facts.template)
        val ongoing = facts.ongoing || (facts.flags and FLAG_ONGOING_EVENT) != 0
        val blob = blob(facts)
        if (CallStatusFilter.isStatusNotification(facts.title, facts.text, facts.subText, facts.callPerson)) {
            return VoipParseDecision(null, "status banner")
        }
        val missed = looksMissed(blob)
        val channelCall = facts.channelId.orEmpty().contains("call", ignoreCase = true)
        val signal = facts.category.equals("call", true) ||
            callStyle ||
            channelCall ||
            facts.hasFullScreenIntent ||
            (ongoing && callStyle) ||
            looksIncoming(blob) ||
            missed
        if (!signal) return VoipParseDecision(null, "not a call notification")
        if (known == null && !facts.category.equals("call", true) && !callStyle && !facts.hasFullScreenIntent) {
            return VoipParseDecision(null, "unknown package")
        }
        if (known == null && isSystemDialer(facts.packageName)) {
            return VoipParseDecision(null, "system dialer excluded")
        }
        val app = known ?: facts.packageName
        val notice = notice(facts, app, missed && !looksIncoming(blob))
        val reason = when {
            missed && !looksIncoming(blob) -> "missed-call fallback"
            channelCall -> "channel id contains call"
            facts.hasFullScreenIntent -> "fullScreenIntent"
            callStyle -> "CallStyle"
            facts.category.equals("call", true) -> "category=call"
            else -> "incoming call text"
        }
        return VoipParseDecision(notice, reason)
    }

    fun fallback(
        packageName: String,
        title: String?,
        text: String?,
        subText: String? = null,
        callPerson: String? = null,
    ): VoipCallNotice {
        val app = appName(packageName) ?: packageName
        return notice(
            VoipNotificationFacts(packageName, title = title, text = text, subText = subText, callPerson = callPerson),
            app,
            missed = false,
        )
    }

    fun isCallStyleTemplate(template: String?): Boolean {
        val value = template.orEmpty()
        return value.endsWith("CallStyle") || value.contains("CallStyle")
    }

    fun looksIncoming(text: String): Boolean {
        val t = text.lowercase()
        if (looksMissed(t) && !t.contains("incoming")) return false
        return t.contains("incoming") ||
            t.contains("is calling") ||
            t.contains("calling you") ||
            t.contains("calling...") ||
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

    fun looksMissedFallback(text: String): Boolean {
        val t = text.lowercase().trim()
        if (looksMissed(t)) return true
        return t == "incoming call" || t == "calling..." || t == "calling…" || t.contains("calling...")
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
        if (looksMissedFallback(stripped) || looksIncoming(stripped) || looksMissed(stripped)) return null
        if (CallStatusFilter.isStatusText(stripped)) return null
        if (stripped.startsWith("ndid_", ignoreCase = true)) return null
        return stripped
    }

    fun extractNumber(text: String): String? {
        val match = Regex("""\+?[0-9][0-9\-\s().]{6,}[0-9]""").find(text) ?: return null
        val digits = match.value.filter { it.isDigit() || it == '+' }
        return digits.takeIf { it.count { ch -> ch.isDigit() } >= 7 }
    }

    fun shortcutCaller(shortcutId: String?, label: String?): String? {
        usableCaller(label)?.let { return it }
        val id = shortcutId?.trim().orEmpty()
        if (id.isEmpty() || id.startsWith("ndid_", ignoreCase = true)) return null
        return usableCaller(id)
    }

    private fun blob(facts: VoipNotificationFacts): String =
        listOfNotNull(
            facts.callPerson,
            facts.title,
            facts.text,
            facts.subText,
            facts.remoteText,
            facts.ticker,
            facts.shortcutLabel,
            facts.people.joinToString(" ").ifBlank { null },
            facts.messagingTexts.joinToString(" ").ifBlank { null },
        ).joinToString(" ")

    private fun notice(facts: VoipNotificationFacts, app: String, missed: Boolean): VoipCallNotice {
        val blob = blob(facts)
        val number = extractNumber(blob)
            ?: facts.title?.takeIf { com.squeezecoin.pandorashield.engine.CallRules.looksLikePhone(it) }
                ?.let { com.squeezecoin.pandorashield.engine.CallRules.toE164Us(it) ?: it }
        val remoteLines = facts.remoteText.orEmpty().lines()
        val caller = usableCaller(facts.callPerson)
            ?: facts.people.firstNotNullOfOrNull { usableCaller(it) }
            ?: usableCaller(facts.title)
            ?: usableCaller(facts.text)
            ?: facts.messagingTexts.firstNotNullOfOrNull { usableCaller(it) }
            ?: remoteLines.firstNotNullOfOrNull { usableCaller(it) }
            ?: usableCaller(facts.remoteText)
            ?: usableCaller(facts.subText)
            ?: usableCaller(facts.ticker)
            ?: shortcutCaller(null, facts.shortcutLabel)
            ?: number
            ?: UNKNOWN_CALLER
        return VoipCallNotice(app, caller, number, true, facts.packageName, missed)
    }
}
