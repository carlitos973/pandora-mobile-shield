package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import com.squeezecoin.pandorashield.data.HomeStats
import com.squeezecoin.pandorashield.data.ReceiptEntity
import org.junit.Test

class LinkReceiptRepairTest {
    @Test
    fun olderNotVerifiedLinkRowsAreQueuedForRejudge() {
        val stale = receipt(
            "old-ogi",
            "NOTIFY_LINK",
            "https://oginstagram.com/reel/Dhp1CtDiSXF",
            "Not verified yet",
            "WHY: DNS: resolved · domain age: RDAP failed · cert: issuer CN=WE1,O=Google Trust Services · lists: no list hit · Safe Browsing not configured · Not verified yet · retry queued",
            "INCOMPLETE",
        )
        val legit = receipt("ok", "NOTIFY_LINK", "https://squeezecoinhq.com", "Legit", "WHY: Allowlisted", "PASS")
        val call = receipt("call", "VOIP_CALL", "Carlos", "Not trusted", "No contact match", "HOLD", kind = "CALL")
        val pending = LinkReceiptRepair.pending(listOf(stale, legit, call))
        assertThat(pending.map { it.receiptId }).containsExactly("old-ogi")
        assertThat(LinkReceiptRepair.foundLink(stale.subject).host).isEqualTo("oginstagram.com")
        assertThat(SiteAllowlist.lookalikeOf("oginstagram.com")).isEqualTo("instagram.com")
        assertThat(HomeStats.linkWhy(stale)).contains("Not verified yet")
    }

    private fun receipt(
        id: String,
        source: String,
        subject: String,
        headline: String,
        reason: String,
        gate: String,
        kind: String = "LINK",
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
        createdAt = 1,
        sourceKind = source,
        packageName = "com.instagram.android",
    )
}
