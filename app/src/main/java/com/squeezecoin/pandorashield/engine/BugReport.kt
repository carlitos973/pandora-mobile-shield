package com.squeezecoin.pandorashield.engine

import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

data class BugDeviceInfo(
    val versionName: String,
    val versionCode: Int,
    val androidRelease: String,
    val sdkInt: Int,
    val model: String,
)

data class BugReceiptInfo(
    val receiptId: String,
    val headline: String,
    val reason: String,
    val json: String,
)

data class BugSendPlan(
    val action: String,
    val to: String,
    val subject: String,
    val body: String,
    val attachments: List<String>,
)

object BugReportRedactor {
    private val EMAIL = Regex("""[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}""")
    private val PHONE = Regex("""(?<!\d)(?:\+?1[\s.\-]?)?(?:\(?\d{3}\)?[\s.\-]?)\d{3}[\s.\-]?\d{4}(?!\d)""")
    private val OTP = Regex("""(?<!\d)\d{4,8}(?!\d)""")
    private val SEED = Regex("""\b(?:[a-z]{3,12}\s+){11,23}[a-z]{3,12}\b""")

    fun redact(text: String): String {
        var out = EMAIL.replace(text, "[redacted email]")
        out = PHONE.replace(out, "[redacted phone]")
        out = SEED.replace(out, "[redacted seed phrase]")
        out = OTP.replace(out, "[redacted code]")
        return out
    }
}

object BugReportBuilder {
    const val RECIPIENT = "gitlawbmercenary@proton.me"

    fun build(
        title: String,
        whatWentWrong: String,
        device: BugDeviceInfo,
        receipt: BugReceiptInfo?,
        logs: List<String>,
        now: ZonedDateTime = ZonedDateTime.now(ZoneId.of("America/Chicago")),
    ): String {
        val stamp = now.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm z"))
        val raw = buildString {
            appendLine("Pandora bug report")
            appendLine("title: ${title.ifBlank { "untitled" }}")
            appendLine("what went wrong:")
            appendLine(whatWentWrong.ifBlank { "(none)" })
            appendLine("app: ${device.versionName} (${device.versionCode})")
            appendLine("android: ${device.androidRelease} (SDK ${device.sdkInt})")
            appendLine("device: ${device.model}")
            appendLine("time: $stamp")
            if (receipt != null) {
                appendLine("receipt id: ${receipt.receiptId}")
                appendLine("receipt headline: ${receipt.headline}")
                appendLine("receipt checks:")
                appendLine(receipt.reason)
                appendLine("receipt json:")
                appendLine(receipt.json)
            }
            appendLine("logs:")
            logs.takeLast(200).forEach { appendLine(it) }
        }
        return BugReportRedactor.redact(raw)
    }

    fun subject(title: String, versionName: String = "4o3"): String {
        val short = title.trim().ifBlank { "report" }.take(40)
        return "Pandora bug: $short ($versionName)"
    }

    fun sendPlan(title: String, body: String, reportFile: String, screenshotFile: String?): BugSendPlan {
        val attachments = listOfNotNull(reportFile, screenshotFile)
        return BugSendPlan(
            action = if (attachments.size > 1) "android.intent.action.SEND_MULTIPLE" else "android.intent.action.SEND",
            to = RECIPIENT,
            subject = subject(title),
            body = body,
            attachments = attachments,
        )
    }
}
