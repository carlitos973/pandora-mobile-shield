package com.squeezecoin.pandorashield.ui

import com.google.common.truth.Truth.assertThat
import com.squeezecoin.pandorashield.data.ReceiptEntity
import org.junit.Test

class LinksNotificationsScreenTest {
    @Test
    fun linksScreenHasOneRowPerLinkWithReasonAndOpensReceipt() {
        val receipts = listOf(
            receipt("l1", "NOTIFY_LINK", "https://youtube.com/watch", "Legit", "WHY: Allowlisted (Pandora safe list) · Domain 19 yrs old · no scam-list hits · cert OK", "com.discord"),
            receipt("l2", "NOTIFY_LINK", "https://oginstagram.com/login", "Suspicious", "WHY: Copycat of instagram.com · registered 12 days ago", "org.telegram.messenger"),
            receipt("l3", "NOTIFY_LINK", "https://bk.com/menu", "Not verified yet", "WHY: feeds loading", "com.google.android.gm"),
            receipt("n1", "NOTIFY_ALL", "YouTube", "Notification scanned", "App com.google.android.youtube · sender YouTube · links https://youtube.com/watch · Legit", "com.google.android.youtube"),
        )
        val rows = LinksScannedViewModel.rows(receipts)
        assertThat(rows).hasSize(3)
        assertThat(rows.map { it.receiptId }).containsExactly("l1", "l2", "l3")
        assertThat(rows.first { it.receiptId == "l1" }.why).contains("Allowlisted (Pandora safe list)")
        assertThat(rows.first { it.receiptId == "l2" }.why).contains("Copycat of instagram.com")
        assertThat(rows.first { it.receiptId == "l3" }.retrying).isTrue()
        assertThat(rows.first { it.receiptId == "l3" }.why).contains("retry queued")
        val opened = LinksScannedViewModel.receipt(receipts, "l2")
        assertThat(opened?.receiptId).isEqualTo("l2")
        assertThat(opened?.subject).isEqualTo("https://oginstagram.com/login")
    }

    @Test
    fun notificationsScreenHasOneRowPerNotificationWithReasonAndOpensReceipt() {
        val receipts = listOf(
            receipt("n1", "NOTIFY_ALL", "Squeeze Coin", "Notification scanned", "App org.telegram.messenger · sender Squeeze Coin · links https://squeezecoinhq.com · Legit", "org.telegram.messenger"),
            receipt("n2", "NOTIFY_ALL", "Gmail", "Notification scanned", "App com.google.android.gm · sender Gmail · links none · No link found", "com.google.android.gm"),
            receipt("l1", "NOTIFY_LINK", "https://squeezecoinhq.com", "Legit", "WHY: Allowlisted (Pandora safe list)", "org.telegram.messenger"),
        )
        val rows = NotificationsScannedViewModel.rows(receipts)
        assertThat(rows).hasSize(2)
        assertThat(rows.map { it.receiptId }).containsExactly("n1", "n2")
        assertThat(rows.first { it.receiptId == "n1" }.why).contains("links https://squeezecoinhq.com")
        assertThat(rows.first { it.receiptId == "n1" }.title).isEqualTo("Telegram")
        val opened = NotificationsScannedViewModel.receipt(receipts, "n2")
        assertThat(opened?.receiptId).isEqualTo("n2")
        assertThat(opened?.headline).isEqualTo("Notification scanned")
    }

    private fun receipt(
        id: String,
        source: String,
        subject: String,
        headline: String,
        reason: String,
        pkg: String,
    ) = ReceiptEntity(
        receiptId = id,
        hash = "h$id",
        kind = "LINK",
        gate = if (headline == "Legit") "PASS" else if (headline == "Not verified yet") "INCOMPLETE" else "HOLD",
        pandoraVerdict = headline,
        subject = subject,
        reason = reason,
        headline = headline,
        json = "{}",
        createdAt = id.last().digitToInt().toLong(),
        sourceKind = source,
        packageName = pkg,
    )
}
