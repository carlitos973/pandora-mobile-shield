package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class BugReportTest {
    @Test
    fun redactsPhonesEmailsCodesAndSeedPhrases() {
        val seed = "abandon ability able about above absent absorb abstract absurd abuse access accident"
        val raw = "call +1 (754) 256-9166 or mail carlos@example.com code 482913 seed $seed"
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
            device = BugDeviceInfo("4o10-debug", 25, "16", 36, "moto g"),
            receipt = BugReceiptInfo(
                receiptId = "PBM-125",
                headline = "Suspicious",
                reason = "WHY: Domain 19 yrs old · no scam-list hits · DNS ok",
                json = """{"receipt_id":"PBM-125","gate":"HOLD"}""",
            ),
            logs = PandoraLog.snapshot(),
            now = ZonedDateTime.of(2027, 1, 1, 15, 8, 0, 0, ZoneId.of("America/Chicago")),
        )
        assertThat(body).contains("receipt id: PBM-125")
        assertThat(body).contains("Domain 19 yrs old")
        assertThat(body).contains("PandoraLink verdict host=youtube.com")
        assertThat(body).contains("4o10-debug (25)")
        assertThat(body).contains("CST")
    }

    @Test
    fun sendPlanUsesRecipientSubjectAndAttachments() {
        val plan = BugReportBuilder.sendPlan(
            title = "wrong verdict",
            body = "report body",
            reportFile = "pandora-bug-report.txt",
            screenshotFile = "screenshot.png",
            versionName = "4o10-debug",
            versionCode = 25,
        )
        assertThat(plan.to).isEqualTo("gitlawbmercenary@proton.me")
        assertThat(plan.subject).isEqualTo("Pandora bug: wrong verdict (4o10)")
        assertThat(plan.versionName).isEqualTo("4o10-debug")
        assertThat(plan.versionCode).isEqualTo(25)
        assertThat(plan.action).isEqualTo("android.intent.action.SEND_MULTIPLE")
        assertThat(plan.mimeType).isEqualTo("*/*")
        assertThat(plan.attachments).containsExactly("pandora-bug-report.txt", "screenshot.png").inOrder()
        val single = BugReportBuilder.sendPlan("scan failed", "body", "pandora-bug-report.txt", null, "4o10-debug", 25)
        assertThat(single.action).isEqualTo("android.intent.action.SEND")
        assertThat(single.mimeType).isEqualTo("text/plain")
        assertThat(single.attachments).containsExactly("pandora-bug-report.txt")
        assertThat(single.subject).contains("(4o10)")
    }

    @Test
    fun draftSubjectAndPreviewContainBuildConfigVersion() {
        val version = com.squeezecoin.pandorashield.BuildConfig.VERSION_NAME
        val code = com.squeezecoin.pandorashield.BuildConfig.VERSION_CODE
        val preview = BugReportBuilder.build(
            title = "wrong verdict",
            whatWentWrong = "scan looked wrong",
            device = BugDeviceInfo(version, code, "16", 36, "moto g"),
            receipt = null,
            logs = emptyList(),
        )
        val plan = BugReportBuilder.sendPlan("wrong verdict", preview, "pandora-bug-report.txt", null, version, code)
        assertThat(version).contains("1.0.1")
        assertThat(preview).contains(version)
        assertThat(preview).contains("($code)")
        assertThat(plan.subject).contains(version.removeSuffix("-debug"))
        assertThat(plan.versionName).isEqualTo(version)
    }

    @Test
    fun screenshotMimeAndExtensionFollowThePickedType() {
        assertThat(BugReportBuilder.screenshotExtension("image/png")).isEqualTo("png")
        assertThat(BugReportBuilder.screenshotExtension("image/webp")).isEqualTo("webp")
        assertThat(BugReportBuilder.screenshotExtension("image/jpeg")).isEqualTo("jpg")
        assertThat(BugReportBuilder.screenshotMime("png")).isEqualTo("image/png")
        assertThat(BugReportBuilder.screenshotMime("webp")).isEqualTo("image/webp")
        assertThat(BugReportBuilder.screenshotMime("jpg")).isEqualTo("image/jpeg")
    }
}
