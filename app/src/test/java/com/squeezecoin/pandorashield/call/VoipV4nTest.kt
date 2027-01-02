package com.squeezecoin.pandorashield.call

import com.google.common.truth.Truth.assertThat
import com.squeezecoin.pandorashield.data.HomeStats
import com.squeezecoin.pandorashield.data.ReceiptEntity
import org.junit.Before
import org.junit.Test

class VoipV4nTest {
    @Before
    fun reset() {
        VoipRingSession.clear()
    }

    @Test
    fun trustedRowsKeepCapabilityBadgeAndScopedTrustLabel() {
        val discord = row("d", "VOIP_CALL", "PASS", "SqueezeCoin", "Discord friend (DM call rang)", "com.discord")
        val number = row("n", "VOIP_CALL", "PASS", "Carlos Rivera", "Matched contact by number", "com.whatsapp")
        val name = row("m", "VOIP_CALL", "PASS", "Carlos Rivera", "Matched by display name only. VoIP apps do not expose verified numbers to notification listeners.", "org.telegram.messenger")
        val list = row("t", "VOIP_CALL", "PASS", "Squeeze Coin", "Trusted caller", "org.telegram.messenger")
        val telecom = row("p", "PSTN_CALL", "PASS", "Carlos Rivera", "Matched contact by number. Saved contact.", null)

        assertThat(HomeStats.callBadge(discord)).isEqualTo("VOIP-NOTIFY · WARN ONLY")
        assertThat(HomeStats.trustScope(discord)).isEqualTo("DISCORD FRIEND")
        assertThat(HomeStats.callBadge(number)).isEqualTo("VOIP-NOTIFY · WARN ONLY")
        assertThat(HomeStats.trustScope(number)).isEqualTo("IN CONTACTS")
        assertThat(HomeStats.trustScope(name)).isEqualTo("NAME MATCH")
        assertThat(name.reason).contains("VoIP apps do not expose verified numbers")
        assertThat(HomeStats.trustScope(list)).isEqualTo("TRUSTED LIST")
        assertThat(HomeStats.callBadge(telecom)).isEqualTo("TELECOM · CAN BLOCK")
        assertThat(HomeStats.trustScope(telecom)).isEqualTo("IN CONTACTS")
        assertThat(CallAlert.scopedBody("VOIP-NOTIFY · WARN ONLY", "NAME MATCH", "Telegram", "Carlos Rivera", false, true))
            .contains("VOIP-NOTIFY · WARN ONLY")
        assertThat(CallAlert.scopedBody("VOIP-NOTIFY · WARN ONLY", "NAME MATCH", "Telegram", "Carlos Rivera", false, true))
            .contains("NAME MATCH")
        assertThat(VoipFriendTrust.scopeLabel("Matched by display name only")).isEqualTo("NAME MATCH")
    }

    @Test
    fun repeatedUpdatesOfOneRingStayOneSession() {
        val first = VoipRingSession.open("org.telegram.messenger", "ring-1", "Unknown caller", missed = false, now = 1_000)
        val again = VoipRingSession.open("org.telegram.messenger", "ring-1", "Squeeze Coin", missed = false, now = 2_000)
        val updated = VoipRingSession.update(again, "Squeeze Coin", "receipt-1", missed = false)
        assertThat(again.alertId).isEqualTo(first.alertId)
        assertThat(updated.alertId).isEqualTo(first.alertId)
        assertThat(VoipRingSession.current("org.telegram.messenger", 3_000)?.receiptId).isEqualTo("receipt-1")
    }

    @Test
    fun redialAfterHangUpStartsANewSession() {
        val first = VoipRingSession.open("com.whatsapp", "ring-1", "Carlos Rivera", missed = false, now = 1_000)
        VoipRingSession.close("com.whatsapp")
        val redial = VoipRingSession.open("com.whatsapp", "ring-2", "Carlos Rivera", missed = false, now = 5_000)
        assertThat(redial.alertId).isNotEqualTo(first.alertId)
        assertThat(redial.key).isEqualTo("ring-2")
    }

    @Test
    fun missedCallEndsTheSessionSoTheNextRingIsNew() {
        val first = VoipRingSession.open("com.discord", "CALL_RING", "SqueezeCoin", missed = false, now = 1_000)
        VoipRingSession.update(first, "SqueezeCoin", "receipt-1", missed = true)
        VoipRingSession.close("com.discord")
        assertThat(VoipRingSession.current("com.discord", 2_000)).isNull()
        val redial = VoipRingSession.open("com.discord", "CALL_RING", "SqueezeCoin", missed = false, now = 3_000)
        assertThat(redial.alertId).isNotEqualTo(first.alertId)
    }

    @Test
    fun legacyUnknownAppRowIsMarkedAndDoesNotCrash() {
        val legacy = ReceiptEntity(
            receiptId = "legacy-1231",
            hash = "h",
            kind = "CALL",
            gate = "HOLD",
            pandoraVerdict = "WATCH",
            subject = "Unknown",
            reason = "No contact match.",
            headline = "VoIP call warning",
            json = "not-json",
            createdAt = 1_231,
            sourceKind = "VOIP_CALL",
            packageName = null,
        )
        val plan = CallHistoryRepair.plan(listOf(legacy), emptyList())
        assertThat(plan.deleteIds).isEmpty()
        val marked = plan.updates.single { it.receiptId == "legacy-1231" }
        assertThat(marked.headline).isEqualTo("Old build row")
        assertThat(HomeStats.callLabel(marked)).isEqualTo("Old build row")
        assertThat(HomeStats.sourceApp(marked)).isEqualTo("Unknown app")
        assertThat(HomeStats.callBadge(marked)).isEqualTo("VOIP-NOTIFY · WARN ONLY")
    }

    private fun row(
        id: String,
        source: String,
        gate: String,
        subject: String,
        reason: String,
        packageName: String?,
    ) = ReceiptEntity(
        receiptId = id,
        hash = "h$id",
        kind = "CALL",
        gate = gate,
        pandoraVerdict = gate,
        subject = subject,
        reason = reason,
        headline = if (gate == "PASS") "Trusted" else "Not trusted",
        json = "{}",
        sourceKind = source,
        packageName = packageName,
    )
}
