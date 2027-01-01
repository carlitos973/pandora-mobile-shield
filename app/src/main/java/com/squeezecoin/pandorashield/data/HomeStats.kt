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
        callsScreened = rows.count { isCall(it) }.toLong(),
        casChecked = rows.count { isCaCheck(it) }.toLong(),
    )

    fun rows(kind: HomeStatKind, rows: List<ReceiptEntity>): List<ReceiptEntity> {
        val filtered = when (kind) {
            HomeStatKind.DOMAINS -> rows.filter { isDomainBlock(it) }
            HomeStatKind.LINKS -> rows.filter { isLinkScan(it) }
            HomeStatKind.NOTIFICATIONS -> rows.filter { isNotification(it) }
            HomeStatKind.CALLS -> rows.filter { isCall(it) }
            HomeStatKind.CAS -> rows.filter { isCaCheck(it) }
        }
        return filtered.sortedByDescending { it.createdAt }
    }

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

    fun isNotification(row: ReceiptEntity): Boolean = row.sourceKind == "NOTIFY_ALL"

    fun isNotificationLog(row: ReceiptEntity): Boolean =
        row.headline == "Notification logged" ||
            row.reason.startsWith("Logged notification")

    fun isLinkScan(row: ReceiptEntity): Boolean {
        if (row.sourceKind != "NOTIFY_ALL" || isNotificationLog(row)) return false
        if (Extractor.isSolanaAddress(row.subject)) return false
        return looksLikeLink(row.subject)
    }

    fun isCall(row: ReceiptEntity): Boolean =
        row.kind == "CALL" || row.sourceKind == "PSTN_CALL" || row.sourceKind == "VOIP_CALL"

    fun isCaCheck(row: ReceiptEntity): Boolean {
        if (row.kind == "CA" || row.kind == "TX") return true
        if (row.sourceKind == "NOTIFY_ALL" && !isNotificationLog(row) && Extractor.isSolanaAddress(row.subject)) return true
        if (row.kind in setOf("SHARE", "CLIPBOARD", "MANUAL") && Extractor.isSolanaAddress(row.subject)) return true
        return false
    }

    fun sourceApp(row: ReceiptEntity): String {
        val pkg = row.packageName?.takeIf { it.isNotBlank() }
            ?: packageFromJson(row.json)
            ?: row.subject.takeIf { isNotificationLog(row) }
        return labelForPackage(pkg)
    }

    fun callLabel(row: ReceiptEntity): String {
        if (row.sourceKind == "VOIP_CALL") {
            val matched = row.gate == "PASS" ||
                row.reason.contains("Matched by number") ||
                row.reason.contains("Matched by display name")
            return if (matched) "In contacts" else "Not trusted"
        }
        return if (row.gate == "PASS") "Trusted" else "Not trusted"
    }

    fun callWho(row: ReceiptEntity): String = row.subject.ifBlank { "Unknown" }

    fun labelForPackage(packageName: String?): String {
        val pkg = packageName.orEmpty()
        return when {
            pkg.isBlank() -> "Unknown app"
            pkg == "com.google.android.apps.messaging" || pkg.contains("mms") || pkg.contains(".messaging") -> "Messages"
            pkg.startsWith("org.telegram.messenger") || pkg == "org.thunderdog.challegram" -> "Telegram"
            pkg == "com.twitter.android" || pkg == "com.x.android" -> "X"
            pkg.startsWith("chat.simplex") -> "SimpleX"
            pkg.startsWith("com.whatsapp") -> "WhatsApp"
            pkg == "org.thoughtcrime.securesms" -> "Signal"
            pkg == "com.discord" -> "Discord"
            pkg.startsWith("com.facebook.orca") || pkg.startsWith("com.facebook.mlite") -> "Messenger"
            pkg == "com.google.android.apps.googlevoice" -> "Google Voice"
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
