package com.squeezecoin.pandorashield.call

data class VoipCallNotice(
    val app: String,
    val caller: String,
    val number: String?,
    val incoming: Boolean,
    val packageName: String = "",
    val missed: Boolean = false,
    val isDm: Boolean = false,
    val personUri: String? = null,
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
    val titleBig: String? = null,
    val conversationName: String? = null,
    val tag: String? = null,
    val groupKey: String? = null,
    val hasAnswerIntent: Boolean = false,
    val hasDeclineIntent: Boolean = false,
    val callType: String? = null,
    val isDm: Boolean = false,
    val personUri: String? = null,
    val username: String? = null,
    val jid: String? = null,
    val hasHangUpIntent: Boolean = false,
    val showChronometer: Boolean = false,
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
    const val FLAG_GROUP_SUMMARY = 0x00000200
    private val CHAT_SUMMARY = Regex("""(?i)^\d+\s+new messages?(?:\s+from\s+\d+\s+chats?)?$""")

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
        "com.instagram.android" to "Instagram",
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
        channelId: String? = null,
        tag: String? = null,
    ): VoipCallNotice? = decide(
        VoipNotificationFacts(
            packageName = packageName,
            channelId = channelId,
            category = category,
            title = title,
            text = text,
            subText = subText,
            callStyle = callStyle,
            callPerson = callPerson,
            tag = tag,
        ),
    ).notice

    fun decide(facts: VoipNotificationFacts): VoipParseDecision {
        if (isSystemDialer(facts.packageName)) {
            return VoipParseDecision(null, "system dialer excluded")
        }
        if (isStrictMessagingApp(facts.packageName) && !isStrictMessagingCall(facts)) {
            return VoipParseDecision(null, "instagram or messenger dm")
        }
        if (facts.packageName == "com.discord" && !isRealDiscordCall(facts)) {
            return VoipParseDecision(null, "discord message")
        }
        val known = appName(facts.packageName)
        val callStyle = facts.callStyle || isCallStyleTemplate(facts.template)
        val ongoing = facts.ongoing || (facts.flags and FLAG_ONGOING_EVENT) != 0
        val blob = blob(facts)
        if (CallStatusFilter.isStatusNotification(facts.title, facts.text, facts.subText, facts.callPerson)) {
            return VoipParseDecision(null, "status banner")
        }
        if (isChatSummary(facts)) {
            return VoipParseDecision(null, "chat summary")
        }
        if (CallJunkFilter.isJunkNotification(facts.title, facts.text, facts.callPerson) ||
            CallJunkFilter.isDiscordChannelMessage(facts.titleBig) ||
            CallJunkFilter.isDiscordChannelMessage(facts.remoteText)
        ) {
            return VoipParseDecision(null, "not a call")
        }
        val missedText = looksMissed(ownCallText(facts))
        val discordRing = isDiscordRing(facts)
        val ringing = (isRinging(facts, callStyle, ongoing) || discordRing) && !missedText
        if (isGroupSummary(facts) && !ringing) {
            return VoipParseDecision(null, "group summary")
        }
        val missed = missedText && !ringing
        val channelCall = facts.channelId.orEmpty().contains("call", ignoreCase = true)
        val signal = facts.category.equals("call", true) ||
            callStyle ||
            channelCall ||
            facts.hasFullScreenIntent ||
            (ongoing && callStyle) ||
            looksIncoming(blob) ||
            missed ||
            ringing ||
            discordRing
        if (!signal) return VoipParseDecision(null, "not a call notification")
        if (known == null && !facts.category.equals("call", true) && !callStyle && !facts.hasFullScreenIntent) {
            return VoipParseDecision(null, "unknown package")
        }
        if (known == null && isSystemDialer(facts.packageName)) {
            return VoipParseDecision(null, "system dialer excluded")
        }
        val app = known ?: facts.packageName
        val notice = notice(facts, app, missed)
        val reason = when {
            missed -> "missed-call fallback"
            ringing -> "ringing"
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

    fun isRinging(facts: VoipNotificationFacts, callStyle: Boolean = facts.callStyle, ongoing: Boolean = facts.ongoing): Boolean {
        if (looksMissed(listOfNotNull(facts.title, facts.text, facts.ticker).joinToString(" "))) return false
        return facts.category.equals("call", true) ||
            facts.hasFullScreenIntent ||
            ongoing ||
            callStyle ||
            facts.channelId.orEmpty().contains("call", ignoreCase = true) ||
            isDiscordRing(facts)
    }

    fun isRealDiscordCall(facts: VoipNotificationFacts): Boolean {
        if (facts.category.equals("call", true)) return true
        if (facts.callStyle || isCallStyleTemplate(facts.template)) return true
        if (facts.tag.orEmpty().startsWith("CALL_RING")) return true
        if (facts.groupKey.orEmpty().contains("GROUP_CALL_RING")) return true
        if (facts.hasAnswerIntent || facts.hasDeclineIntent || facts.hasHangUpIntent) return true
        val text = ownCallText(facts)
        return looksIncoming(text) || looksMissed(text)
    }

    fun isDiscordRing(facts: VoipNotificationFacts): Boolean {
        val tagRing = facts.tag.orEmpty().startsWith("CALL_RING")
        val groupRing = facts.groupKey.orEmpty().contains("GROUP_CALL_RING")
        val callExtras = facts.hasAnswerIntent || facts.hasDeclineIntent ||
            !facts.callType.isNullOrBlank() || !facts.callPerson.isNullOrBlank()
        return tagRing || groupRing || (facts.category.equals("call", true) && callExtras)
    }

    fun isCallPosted(category: String?, tag: String?): Boolean =
        category.equals("call", true) || tag.orEmpty().startsWith("CALL_RING")

    fun isAppLabel(raw: String?, app: String? = null): Boolean {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return false
        if (app != null && value.equals(app, ignoreCase = true)) return true
        return PACKAGES.values.any { value.equals(it, ignoreCase = true) } ||
            value.equals("Telegram", true) ||
            value.equals("WhatsApp", true) ||
            value.equals("Instagram", true) ||
            value.equals("Messenger", true)
    }

    fun isStrictMessagingApp(packageName: String): Boolean {
        val pkg = packageName.lowercase()
        return pkg == "com.instagram.android" || pkg.startsWith("com.instagram.android.") ||
            pkg == "com.facebook.orca" || pkg.startsWith("com.facebook.orca.") ||
            pkg == "com.facebook.mlite" || pkg.startsWith("com.facebook.mlite.")
    }

    fun isKnownVoipCallChannel(channelId: String?): Boolean {
        val channel = channelId.orEmpty().lowercase()
        if (channel.isBlank()) return false
        if (channel == "ig_direct") return false
        return channel.contains("call") || channel.contains("voip") || channel.contains("rtc")
    }

    fun isStrictMessagingCall(facts: VoipNotificationFacts): Boolean {
        val tag = facts.tag.orEmpty()
        val channel = facts.channelId.orEmpty()
        if (channel.equals("ig_direct", true) || tag.startsWith("direct|")) return false
        val callStyle = facts.callStyle || isCallStyleTemplate(facts.template)
        return facts.category.equals("call", true) || callStyle || isKnownVoipCallChannel(facts.channelId)
    }

    fun weakCaller(raw: String?, app: String? = null): Boolean {
        val value = raw?.trim().orEmpty()
        return value.isEmpty() ||
            value.equals("unknown", true) ||
            value.equals(UNKNOWN_CALLER, true) ||
            isAppLabel(value, app)
    }

    fun stripCaller(raw: String?): String {
        var value = raw?.trim()?.trimEnd('!', '?', '.', ' ')?.trim().orEmpty()
        if (value.isEmpty()) return ""
        val prefixes = listOf(
            "incoming video call from ",
            "incoming voice call from ",
            "incoming call from ",
            "incoming call: ",
            "incoming call ",
            "voice call from ",
            "video call from ",
            "telegram: ",
            "telegram · ",
            "call from ",
        )
        val suffixes = listOf(
            " is calling you",
            " is calling",
            " calling you",
            " calling…",
            " calling...",
            " is ringing",
            " ringing",
            " incoming call",
            " voice call",
            " video call",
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
        val drop = setOf("incoming call", "voice call", "video call", "ringing", "calling", "calling…", "calling...", "telegram")
        if (value.lowercase() in drop) return ""
        return value.trim(' ', '·', '-', ':')
    }

    fun usableCaller(raw: String?, app: String? = null): String? {
        val stripped = stripCaller(raw)
        if (stripped.isBlank()) return null
        if (isAppLabel(stripped, app)) return null
        if (com.squeezecoin.pandorashield.engine.CallRules.looksLikePhone(stripped)) return stripped
        if (VoipNameMatch.generic(stripped)) return null
        if (stripped.contains("is calling you", ignoreCase = true)) return null
        if (looksMissedFallback(stripped) || looksIncoming(stripped) || looksMissed(stripped)) return null
        if (CallStatusFilter.isStatusText(stripped)) return null
        if (stripped.startsWith("ndid_", ignoreCase = true)) return null
        if (isChatSummaryText(stripped)) return null
        return stripped
    }

    fun isChatSummaryText(raw: String?): Boolean {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return false
        return CHAT_SUMMARY.matches(value) || value.contains("new messages from", ignoreCase = true)
    }

    fun isChatSummary(facts: VoipNotificationFacts): Boolean =
        listOf(facts.title, facts.titleBig, facts.text, facts.subText, facts.ticker, facts.remoteText)
            .any { isChatSummaryText(it) } ||
            facts.messagingTexts.any { isChatSummaryText(it) }

    fun isGroupSummary(facts: VoipNotificationFacts): Boolean =
        (facts.flags and FLAG_GROUP_SUMMARY) != 0

    fun ownCallText(facts: VoipNotificationFacts): String =
        listOfNotNull(
            facts.title,
            facts.titleBig,
            facts.text,
            facts.subText,
            facts.ticker,
            facts.remoteText,
            facts.messagingTexts.joinToString(" ").ifBlank { null },
        ).joinToString(" ")

    fun callerCandidates(facts: VoipNotificationFacts, app: String): List<Pair<String, String?>> {
        val remoteLines = facts.remoteText.orEmpty().lines()
        return listOf(
            "android.title" to facts.title,
            "android.title.big" to facts.titleBig,
            "android.text" to facts.text,
            "android.callPerson" to facts.callPerson,
            "android.people.list" to facts.people.firstOrNull(),
            "remoteViews" to remoteLines.firstOrNull { usableCaller(it, app) != null },
            "tickerText" to facts.ticker,
            "conversation" to facts.conversationName,
            "shortcut" to facts.shortcutLabel,
        )
    }

    fun resolveCaller(facts: VoipNotificationFacts, app: String): String {
        callerCandidates(facts, app).forEach { (_, raw) ->
            usableCaller(raw, app)?.let { return it }
        }
        facts.people.forEach { usableCaller(it, app)?.let { name -> return name } }
        facts.remoteText.orEmpty().lines().forEach { usableCaller(it, app)?.let { name -> return name } }
        extractNumber(blob(facts))?.let { return it }
        return UNKNOWN_CALLER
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
            facts.titleBig,
            facts.text,
            facts.subText,
            facts.remoteText,
            facts.ticker,
            facts.shortcutLabel,
            facts.people.joinToString(" ").ifBlank { null },
            facts.messagingTexts.joinToString(" ").ifBlank { null },
            facts.conversationName,
            facts.titleBig,
        ).joinToString(" ")

    private fun notice(facts: VoipNotificationFacts, app: String, missed: Boolean): VoipCallNotice {
        val blob = blob(facts)
        val number = extractNumber(blob)
            ?: facts.title?.takeIf { com.squeezecoin.pandorashield.engine.CallRules.looksLikePhone(it) }
                ?.let { com.squeezecoin.pandorashield.engine.CallRules.toE164Us(it) ?: it }
        val caller = resolveCaller(facts, app).let { if (it == UNKNOWN_CALLER && number != null) number else it }
        return VoipCallNotice(app, caller, number, true, facts.packageName, missed, facts.isDm, facts.personUri)
    }
}
