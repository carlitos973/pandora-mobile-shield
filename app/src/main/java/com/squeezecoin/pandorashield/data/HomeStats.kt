package com.squeezecoin.pandorashield.data

import com.squeezecoin.pandorashield.engine.Extractor

enum class HomeStatKind {
    DOMAINS,
    LINKS,
    NOTIFICATIONS,
    CALLS,
    CAS,
}

data class DashboardCounts(
    val domainsBlocked: Long = 0,
    val linksScanned: Long = 0,
    val notificationsScanned: Long = 0,
    val callsScreened: Long = 0,
    val casChecked: Long = 0,
)

/**
 * Home counters are derived from the same receipt rows the list screens show.
 */
object HomeStats {
    fun counts(rows: List<ReceiptEntity>): DashboardCounts = DashboardCounts(
        domainsBlocked = rows.count { isDomainBlock(it) }.toLong(),
        linksScanned = rows.count { isLinkScan(it) }.toLong(),
        notificationsScanned = rows.count { isNotification(it) }.toLong(),
        callsScreened = visibleCalls(rows).size.toLong(),
        casChecked = rows.count { isCaCheck(it) }.toLong(),
    )

    fun rows(kind: HomeStatKind, rows: List<ReceiptEntity>): List<ReceiptEntity> {
        val filtered = when (kind) {
            HomeStatKind.DOMAINS -> rows.filter { isDomainBlock(it) }
            HomeStatKind.LINKS -> rows.filter { isLinkScan(it) }
            HomeStatKind.NOTIFICATIONS -> rows.filter { isNotification(it) }
            HomeStatKind.CALLS -> visibleCalls(rows)
            HomeStatKind.CAS -> rows.filter { isCaCheck(it) }
        }
        return filtered.sortedByDescending { it.createdAt }
    }

    fun counterLine(counts: DashboardCounts): String =
        "Same counts as Home · DNS blocks ${counts.domainsBlocked} · links scanned ${counts.linksScanned} · notifications scanned ${counts.notificationsScanned} · calls screened ${counts.callsScreened} · CAs checked ${counts.casChecked}"

    fun title(kind: HomeStatKind): String = when (kind) {
        HomeStatKind.DOMAINS -> "Domains blocked"
        HomeStatKind.LINKS -> "Links scanned"
        HomeStatKind.NOTIFICATIONS -> "Notifications scanned"
        HomeStatKind.CALLS -> "Calls screened"
        HomeStatKind.CAS -> "CAs checked"
    }

    fun emptyState(kind: HomeStatKind): String = when (kind) {
        HomeStatKind.DOMAINS -> "No domains blocked yet."
        HomeStatKind.LINKS -> "No links scanned yet."
        HomeStatKind.NOTIFICATIONS -> "No notifications scanned yet."
        HomeStatKind.CALLS -> "No calls screened yet."
        HomeStatKind.CAS -> "No contract addresses checked yet."
    }

    fun isDomainBlock(row: ReceiptEntity): Boolean =
        (row.sourceKind == "DNS" || row.kind == "DNS") && row.gate == "BLOCK"

    fun isNotification(row: ReceiptEntity): Boolean =
        row.sourceKind == "NOTIFY_ALL" || row.headline == "Notification scanned" || isNotificationLog(row)

    fun isNotificationLog(row: ReceiptEntity): Boolean =
        row.headline == "Notification logged" ||
            row.reason.startsWith("Logged notification")

    fun isLinkScan(row: ReceiptEntity): Boolean {
        if (row.sourceKind != "NOTIFY_LINK" && row.sourceKind != "NOTIFY_ALL") return false
        if (isNotification(row) && row.sourceKind == "NOTIFY_ALL") return false
        if (isNotificationLog(row)) return false
        if (Extractor.isSolanaAddress(row.subject)) return false
        return looksLikeLink(row.subject)
    }

    fun isCall(row: ReceiptEntity): Boolean {
        val call = row.kind == "CALL" || row.sourceKind == "PSTN_CALL" || row.sourceKind == "VOIP_CALL"
        if (!call) return false
        if (com.squeezecoin.pandorashield.call.CallHistoryRepair.isDialerVoipRow(row)) return false
        if (com.squeezecoin.pandorashield.call.CallJunkFilter.isJunkCallRow(row)) return false
        return !com.squeezecoin.pandorashield.call.CallStatusFilter.isStatusCallRow(row.subject, row.reason, row.headline)
    }

    fun visibleCalls(rows: List<ReceiptEntity>): List<ReceiptEntity> =
        com.squeezecoin.pandorashield.call.CallDedupe.collapse(rows.filter { isCall(it) })

    fun isCaCheck(row: ReceiptEntity): Boolean {
        if (row.kind == "CA" || row.kind == "TX") return true
        if (row.sourceKind == "CA" || row.sourceKind == "TX") return true
        if (row.sourceKind == "NOTIFY_ALL" && !isNotificationLog(row) && Extractor.isSolanaAddress(row.subject)) return true
        if (row.kind in setOf("SHARE", "CLIPBOARD", "MANUAL") && Extractor.isSolanaAddress(row.subject)) return true
        if (row.sourceKind in setOf("SHARE", "CLIPBOARD", "MANUAL") && Extractor.isSolanaAddress(row.subject)) return true
        return false
    }

    fun sourceApp(row: ReceiptEntity): String {
        val pkg = row.packageName?.takeIf { it.isNotBlank() }
            ?: packageFromJson(row.json)
            ?: row.subject.takeIf { isNotificationLog(row) }
        return labelForPackage(pkg)
    }

    fun callLabel(row: ReceiptEntity): String {
        if (isOldBuildRow(row)) return "Old build row"
        if (row.sourceKind == "VOIP_CALL") {
            val matched = row.gate == "PASS" ||
                row.reason.contains("Matched by number") ||
                row.reason.contains("Matched by display name")
            val friend = row.reason.contains("Discord friend") ||
                row.reason.contains("Trusted caller") ||
                row.reason.contains("Saved WhatsApp contact") ||
                row.reason.contains("Person URI")
            return if (matched || friend) "Trusted" else "Not trusted"
        }
        return if (row.gate == "PASS") "Trusted" else "Not trusted"
    }

    fun isOldBuildRow(row: ReceiptEntity): Boolean =
        row.headline.startsWith("Old build row") || row.headline.startsWith("Earlier build")

    fun callWho(row: ReceiptEntity): String {
        if (row.headline.startsWith("Trusted · Discord friend")) return row.headline
        if (row.headline.contains("missed call", ignoreCase = true)) return row.headline
        return row.subject.ifBlank { "Unknown" }
    }

    fun linkVerdict(row: ReceiptEntity): String = when (row.headline) {
        "Legit", "No red flags found", "Suspicious", "Scam-Blocked", "Not verified yet" -> row.headline
        else -> when (row.gate) {
            "BLOCK" -> "Scam-Blocked"
            "HOLD" -> "Suspicious"
            "INCOMPLETE" -> "Not verified yet"
            "CLEAR" -> "No red flags found"
            else -> "Legit"
        }
    }

    fun linkWhy(row: ReceiptEntity): String {
        val why = row.reason.substringAfter("WHY: ", missingDelimiterValue = "")
        val line = if (why.isNotBlank()) {
            why.substringBefore(" · Sender:").substringBefore(". Legit").substringBefore(". Suspicious")
                .substringBefore(". Scam-Blocked").substringBefore(". No red flags found").ifBlank { row.reason }
        } else {
            row.reason
        }
        val withRetry = if (linkVerdict(row) == "Not verified yet" && !line.contains("retry queued")) {
            "$line · Not verified yet · retry queued"
        } else {
            line
        }
        val copycat = Regex("""Copycat of [^·]+""").find(row.reason)?.value?.trim()
        val shown = if (!copycat.isNullOrBlank() && !withRetry.contains(copycat)) "$copycat · $withRetry" else withRetry
        return com.squeezecoin.pandorashield.engine.LinkReceiptRepair.clearLoadingLabels(shown, row.headline, row.gate)
    }

    fun notificationLinksFound(row: ReceiptEntity): String {
        val marker = "links "
        val at = row.reason.indexOf(marker)
        if (at < 0) return "none"
        return row.reason.substring(at + marker.length).substringBefore(" · ").ifBlank { "none" }
    }

    fun notificationResult(row: ReceiptEntity): String {
        val parts = row.reason.split(" · ")
        return parts.lastOrNull()?.ifBlank { row.headline } ?: row.headline
    }

    fun notificationWhy(row: ReceiptEntity): String {
        val retry = if (notificationResult(row).contains("Not verified")) " · Not verified yet · retry queued" else ""
        return "links ${notificationLinksFound(row)} · ${notificationResult(row)}$retry"
    }

    fun linkSender(row: ReceiptEntity): String {
        val reason = row.reason
        val at = reason.indexOf("Sender: ")
        if (at < 0) return "Unknown sender"
        return reason.substring(at + "Sender: ".length).substringBefore('.').ifBlank { "Unknown sender" }
    }

    fun callBadge(row: ReceiptEntity): String =
        if (row.sourceKind == "VOIP_CALL") "VOIP-NOTIFY · WARN ONLY" else "TELECOM · CAN BLOCK"

    fun trustScope(row: ReceiptEntity): String? {
        val reason = row.reason
        return when {
            reason.contains("Discord friend") -> "DISCORD FRIEND"
            reason.contains("Trusted caller") -> "TRUSTED LIST"
            reason.contains("Matched by display name") || reason.contains("Saved WhatsApp contact") -> "NAME MATCH"
            reason.contains(com.squeezecoin.pandorashield.call.ContactResolver.BY_NUMBER) ||
                reason.contains("Matched by number") ||
                reason.contains("Person URI") ||
                reason.contains("Saved contact") ||
                (row.gate == "PASS" && (row.sourceKind == "VOIP_CALL" || row.sourceKind == "PSTN_CALL") &&
                    (reason.contains("Matched contact by number") || reason.contains("Saved contact"))) -> "IN CONTACTS"
            else -> null
        }
    }

    fun callMatchReason(row: ReceiptEntity): String = matchSource(row.reason)

    fun matchSource(reason: String): String = when {
        reason.contains("Discord friend") -> "Discord friend (DM call rang)"
        reason.contains("Trusted caller") || reason.contains("Trusted list") -> "Trusted list"
        reason.contains("Contact name match") ||
            reason.contains("Matched by display name") ||
            reason.contains("Saved WhatsApp contact") -> "Contact name match"
        reason.contains("Known DM partner") -> "Known DM partner"
        reason.contains("Matched synced app contact") -> "Synced app contact"
        reason.contains("PhoneLookup") -> "Contact number match"
        reason.contains("Contact number match") ||
            reason.contains(com.squeezecoin.pandorashield.call.ContactResolver.BY_NUMBER) ||
            reason.contains("Matched by number") ||
            reason.contains("Person URI") ||
            reason.contains("Saved contact") -> "Contact number match"
        else -> "No contact match"
    }

    fun labelForPackage(packageName: String?): String {
        val pkg = packageName.orEmpty()
        return when {
            pkg.isBlank() -> "Unknown app"
            pkg == "com.google.android.apps.messaging" || pkg.contains("mms") || pkg.contains(".messaging") -> "Messages"
            pkg.startsWith("org.telegram.messenger") || pkg == "org.thunderdog.challegram" || pkg == "tw.nekomimi.nekogram" -> "Telegram"
            pkg == "com.twitter.android" || pkg == "com.x.android" -> "X"
            pkg.startsWith("chat.simplex") -> "SimpleX"
            pkg.startsWith("com.whatsapp") -> "WhatsApp"
            pkg == "org.thoughtcrime.securesms" -> "Signal"
            pkg == "com.discord" -> "Discord"
            pkg.startsWith("com.facebook.orca") || pkg.startsWith("com.facebook.mlite") -> "Messenger"
            pkg == "com.google.android.apps.googlevoice" -> "Google Voice"
            pkg == "com.google.android.youtube" -> "YouTube"
            pkg == "com.facebook.katana" -> "Facebook"
            pkg == "com.google.android.gm" -> "Gmail"
            pkg == "com.instagram.android" -> "Instagram"
            else -> pkg
        }
    }

    private fun looksLikeLink(subject: String): Boolean {
        val value = subject.trim()
        if (value.startsWith("http://") || value.startsWith("https://") || value.startsWith("www.")) return true
        return Extractor.hostOf(value) != null
    }

    private fun packageFromJson(json: String): String? {
        val key = "\"package_name\""
        val at = json.indexOf(key)
        if (at < 0) return null
        val colon = json.indexOf(':', at + key.length)
        if (colon < 0) return null
        val start = json.indexOf('"', colon + 1)
        if (start < 0) return null
        val end = json.indexOf('"', start + 1)
        if (end < 0) return null
        return json.substring(start + 1, end).takeIf { it.isNotBlank() }
    }
}
