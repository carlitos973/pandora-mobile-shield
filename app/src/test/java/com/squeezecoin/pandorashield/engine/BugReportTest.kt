package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class BugReportTest {
    @Test
    fun redactsPhonesEmailsCodesAndSeedPhrases() {
        val seed = "abandon ability able about above absent absorb abstract absurd abuse access accident"
        val raw = "call +1 (754) 236-9166 or mail carlos@example.com code 482913 seed $seed"
        val redacted = BugReportRedactor.redact(raw)
        assertThat(redacted).doesNotContain("754")
        assertThat(redacted).doesNotContain("carlos@example.com")
        assertThat(redacted).doesNotContain("482913")
        assertThat(redacted).doesNotContain("abandon ability")
        assertThat(redacted).contains("[redacted phone]")
        assertThat(redacted).contains("[redacted email]")
        assertThat(redacted).contains("[redacted code]")
        assertThat(redacted).contains("[redacted seed phrase]")
    }

    @Test
    fun reportIncludesReceiptChecksAndRecentLogs() {
        PandoraLog.clear()
        PandoraLog.record("PandoraLink verdict host=youtube.com result=Legit")
        val body = BugReportBuilder.build(
            title = "wrong verdict",
            whatWentWrong = "youtube marked suspicious",
            device = BugDeviceInfo("4o3-debug", 18, "16", 36, "moto g"),
            receipt = BugReceiptInfo(
                receiptId = "PBM-123",
                headline = "Suspicious",
                reason = "WHY: Domain 19 yrs old · no scam-list hits · DNS ok",
                json = """{"receipt_id":"PBM-123","gate":"HOLD"}""",
            ),
            logs = PandoraLog.snapshot(),
            now = ZonedDateTime.of(2027, 1, 1, 15, 8, 0, 0, ZoneId.of("America/Chicago")),
        )
        assertThat(body).contains("receipt id: PBM-123")
        assertThat(body).contains("Domain 19 yrs old")
        assertThat(body).contains("PandoraLink verdict host=youtube.com")
        assertThat(body).contains("4o3-debug (18)")
        assertThat(body).contains("CST")
    }

    @Test
    fun sendPlanUsesRecipientSubjectAndAttachments() {
        val plan = BugReportBuilder.sendPlan(
            title = "wrong verdict",
            body = "report body",
            reportFile = "pandora-bug-report.txt",
            screenshotFile = "screenshot.jpg",
        )
        assertThat(plan.to).isEqualTo("gitlawbmercenary@proton.me")
        assertThat(plan.subject).isEqualTo("Pandora bug: wrong verdict (4o3)")
        assertThat(plan.action).isEqualTo("android.intent.action.SEND_MULTIPLE")
        assertThat(plan.attachments).containsExactly("pandora-bug-report.txt", "screenshot.jpg").inOrder()
        val single = BugReportBuilder.sendPlan("scan failed", "body", "pandora-bug-report.txt", null)
        assertThat(single.action).isEqualTo("android.intent.action.SEND")
        assertThat(single.attachments).containsExactly("pandora-bug-report.txt")
    }
}
