package com.squeezecoin.pandorashield.data

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class HomeStatsTest {
    @Test
    fun linksCardCountsOnlyReceiptsWhereALinkWasFound() {
        val rows = listOf(
            receipt("n1", "NOTIFY_ALL", "LINK", "PASS", "com.whatsapp", "Notification logged", "Logged notification from com.whatsapp. No link or contract address was present.", 10),
            receipt("n2", "NOTIFY_ALL", "LINK", "PASS", "com.whatsapp", "Notification logged", "Logged notification from com.whatsapp. No link or contract address was present.", 20),
            receipt("l1", "NOTIFY_LINK", "LINK", "HOLD", "evil.example", "Watch this link", "Suspicious host", 30, "org.telegram.messenger"),
            receipt("l2", "NOTIFY_LINK", "LINK", "BLOCK", "https://phish.test/login", "Blocked link", "Blocked domain", 40, "com.google.android.apps.messaging"),
        )
        val counts = HomeStats.counts(rows)
        assertThat(counts.notificationsScanned).isEqualTo(2)
        assertThat(counts.linksScanned).isEqualTo(2)
        assertThat(HomeStats.rows(HomeStatKind.LINKS, rows).map { it.receiptId }).containsExactly("l2", "l1").inOrder()
        assertThat(HomeStats.rows(HomeStatKind.NOTIFICATIONS, rows)).hasSize(counts.notificationsScanned.toInt())
        assertThat(HomeStats.rows(HomeStatKind.LINKS, rows)).hasSize(counts.linksScanned.toInt())
        assertThat(HomeStats.sourceApp(rows.first { it.receiptId == "l1" })).isEqualTo("Telegram")
        assertThat(HomeStats.sourceApp(rows.first { it.receiptId == "l2" })).isEqualTo("Messages")
    }

    @Test
    fun eachHomeCounterEqualsItsList() {
        val rows = listOf(
            receipt("d1", "DNS", "DNS", "BLOCK", "sowallet.app", "Blocked", "Blocked domain", 1),
            receipt("d2", "DNS", "DNS", "PASS", "example.com", "Clear", "No rule", 2),
            receipt("c1", "PSTN_CALL", "CALL", "PASS", "+17542369166", "Trusted", "Saved contact.", 3),
            receipt("c2", "VOIP_CALL", "CALL", "HOLD", "unknown", "VoIP call warning", "Caller is not in contacts.", 4),
            receipt("c3", "VOIP_CALL", "CALL", "PASS", "Carlos Rivera", "VoIP call noted", "Matched by display name only.", 5),
            receipt("a1", "CA", "CA", "PASS", "AmSLebuF5rPu1GeWswy9TV5baQtQzKVsGGrK5raEbunt", "Checked", "Mint checked", 6),
            receipt("n1", "NOTIFY_ALL", "LINK", "PASS", "chat.simplex.app", "Notification logged", "Logged notification from chat.simplex.app. No link or contract address was present.", 7),
            receipt("l1", "NOTIFY_LINK", "LINK", "PASS", "squeezecoin.com", "Link", "No scam rule", 8, "chat.simplex.app"),
        )
        val counts = HomeStats.counts(rows)
        assertThat(counts.domainsBlocked).isEqualTo(HomeStats.rows(HomeStatKind.DOMAINS, rows).size.toLong())
        assertThat(counts.linksScanned).isEqualTo(HomeStats.rows(HomeStatKind.LINKS, rows).size.toLong())
        assertThat(counts.notificationsScanned).isEqualTo(HomeStats.rows(HomeStatKind.NOTIFICATIONS, rows).size.toLong())
        assertThat(counts.callsScreened).isEqualTo(HomeStats.rows(HomeStatKind.CALLS, rows).size.toLong())
        assertThat(counts.casChecked).isEqualTo(HomeStats.rows(HomeStatKind.CAS, rows).size.toLong())
        assertThat(counts.domainsBlocked).isEqualTo(1)
        assertThat(counts.callsScreened).isEqualTo(3)
        assertThat(counts.casChecked).isEqualTo(1)
        assertThat(counts.linksScanned).isEqualTo(1)
        assertThat(HomeStats.callLabel(rows.first { it.receiptId == "c1" })).isEqualTo("Trusted")
        assertThat(HomeStats.callLabel(rows.first { it.receiptId == "c2" })).isEqualTo("Not trusted")
        assertThat(HomeStats.callLabel(rows.first { it.receiptId == "c3" })).isEqualTo("Trusted")
        assertThat(HomeStats.rows(HomeStatKind.CALLS, rows).map { it.receiptId }).containsExactly("c3", "c2", "c1").inOrder()
    }

    @Test
    fun homeAndScanCountersMatchIncludingNotifications() {
        val rows = listOf(
            receipt("n1", "NOTIFY_ALL", "LINK", "PASS", "com.whatsapp", "Notification scanned", "App com.whatsapp · sender A · links none · No link found", 10),
            receipt("l1", "NOTIFY_LINK", "LINK", "PASS", "https://squeezecoinhq.com", "Legit", "WHY: Allowlisted", 20, "com.whatsapp"),
            receipt("c1", "VOIP_CALL", "CALL", "HOLD", "Squeeze Coin", "Not trusted", "No contact match", 30, "org.telegram.messenger"),
        )
        val counts = HomeStats.counts(rows)
        val scanLine = HomeStats.counterLine(counts)
        assertThat(counts.notificationsScanned).isEqualTo(1)
        assertThat(scanLine).contains("notifications scanned ${counts.notificationsScanned}")
        assertThat(scanLine).contains("links scanned ${counts.linksScanned}")
        assertThat(scanLine).contains("calls screened ${counts.callsScreened}")
        assertThat(scanLine).contains("Same counts as Home")
    }

    @Test
    fun upgradeRepairKeepsCaReceiptsAndHomeCountsThem() {
        val mint = "AmSLebuF5rPu1GeWswy9TV5baQtQzKVsGGrK5raEbunt"
        val cas = (1..23).map { index ->
            receipt(
                "ca$index",
                if (index % 2 == 0) "MANUAL" else "CA",
                if (index % 2 == 0) "MANUAL" else "CA",
                "PASS",
                mint,
                "Checked",
                "Mint checked",
                index.toLong(),
            )
        }
        val junkCall = receipt("junk", "VOIP_CALL", "CALL", "HOLD", "Unknown caller", "Not trusted", "chat summary", 100, "org.telegram.messenger")
        val rows = cas + junkCall
        val plan = com.squeezecoin.pandorashield.call.CallHistoryRepair.plan(rows, emptyList())
        assertThat(plan.deleteIds).doesNotContain("ca1")
        assertThat(plan.deleteIds.none { it.startsWith("ca") }).isTrue()
        val after = rows.filter { it.receiptId !in plan.deleteIds }
        assertThat(HomeStats.counts(after).casChecked).isEqualTo(23)
        assertThat(HomeStats.rows(HomeStatKind.CAS, after)).hasSize(23)
        assertThat(after.count { HomeStats.isCaCheck(it) }).isEqualTo(23)
    }

    @Test
    fun emptyListsHaveCopy() {
        assertThat(HomeStats.emptyState(HomeStatKind.LINKS)).isEqualTo("No links scanned yet.")
        assertThat(HomeStats.emptyState(HomeStatKind.CALLS)).isEqualTo("No calls screened yet.")
        assertThat(HomeStats.emptyState(HomeStatKind.DOMAINS)).isEqualTo("No domains blocked yet.")
        assertThat(HomeStats.emptyState(HomeStatKind.CAS)).isEqualTo("No contract addresses checked yet.")
        assertThat(HomeStats.counts(emptyList()).linksScanned).isEqualTo(0)
    }

    private fun receipt(
        id: String,
        source: String,
        kind: String,
        gate: String,
        subject: String,
        headline: String,
        reason: String,
        createdAt: Long,
        packageName: String? = null,
    ) = ReceiptEntity(
        receiptId = id,
        hash = "h$id",
        kind = kind,
        gate = gate,
        pandoraVerdict = gate,
        subject = subject,
        reason = reason,
        headline = headline,
        json = "{}",
        createdAt = createdAt,
        sourceKind = source,
        packageName = packageName,
    )
}
