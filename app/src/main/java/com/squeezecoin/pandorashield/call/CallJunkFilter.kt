package com.squeezecoin.pandorashield.call

import com.squeezecoin.pandorashield.data.ReceiptEntity

/**
 * Stored or live text that is a chat message or summary, not a call.
 */
object CallJunkFilter {
    private val DISCORD_CHANNEL = Regex(""".+#.*\|.+:.+""")
    private val CHAT_COUNT = Regex("""(?i)\d+\s+new messages?(?:\s+from\s+\d+\s+chats?)?""")

    fun isNotACall(raw: String?): Boolean {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return false
        if (value.equals(VoipCallParser.UNKNOWN_CALLER, ignoreCase = true)) return true
        if (value.equals("Unknown", ignoreCase = true)) return false
        if (VoipCallParser.isChatSummaryText(value)) return true
        if (CHAT_COUNT.containsMatchIn(value)) return true
        if (isDiscordChannelMessage(value)) return true
        return false
    }

    fun isDiscordChannelMessage(raw: String?): Boolean {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return false
        if (DISCORD_CHANNEL.matches(value)) return true
        return value.contains('#') && value.contains('|') && value.contains(':')
    }

    fun isJunkCallRow(row: ReceiptEntity): Boolean {
        if (row.kind != "CALL" && row.sourceKind != "VOIP_CALL" && row.sourceKind != "PSTN_CALL") return false
        return isNotACall(row.subject) ||
            isNotACall(row.headline) ||
            isDiscordChannelMessage(row.reason) ||
            VoipCallParser.isChatSummaryText(row.reason) ||
            row.reason.contains("new messages from", ignoreCase = true)
    }

    fun isJunkNotification(title: String?, text: String?, caller: String? = null): Boolean =
        isDiscordChannelMessage(title) ||
            isDiscordChannelMessage(text) ||
            isDiscordChannelMessage(caller) ||
            VoipCallParser.isChatSummaryText(title) ||
            VoipCallParser.isChatSummaryText(text)
}
