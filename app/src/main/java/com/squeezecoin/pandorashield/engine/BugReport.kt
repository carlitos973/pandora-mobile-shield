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
    val mimeType: String,
    val versionName: String,
    val versionCode: Int,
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
        out = Regex("""(?i)(key|token|auth|secret|sig)=[^&\s]+""").replace(out, "$1=[redacted]")
        out = Regex("""\+[1-9]\d{7,14}""").replace(out, "[redacted phone]")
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

    fun subject(title: String, versionName: String): String {
        val short = title.trim().ifBlank { "report" }.take(40)
        val version = versionName.removeSuffix("-debug")
        return "Pandora bug: $short ($version)"
    }

    fun screenshotExtension(mime: String?): String = when (mime?.lowercase()) {
        "image/png" -> "png"
        "image/webp" -> "webp"
        "image/jpeg", "image/jpg" -> "jpg"
        else -> "jpg"
    }

    fun screenshotMime(extension: String): String = when (extension.lowercase()) {
        "png" -> "image/png"
        "webp" -> "image/webp"
        else -> "image/jpeg"
    }

    fun sendPlan(
        title: String,
        body: String,
        reportFile: String,
        screenshotFile: String?,
        versionName: String,
        versionCode: Int,
    ): BugSendPlan {
        val attachments = listOfNotNull(reportFile, screenshotFile)
        val mixed = attachments.size > 1
        return BugSendPlan(
            action = if (mixed) "android.intent.action.SEND_MULTIPLE" else "android.intent.action.SEND",
            to = RECIPIENT,
            subject = subject(title, versionName),
            body = body,
            attachments = attachments,
            mimeType = if (mixed) "*/*" else "text/plain",
            versionName = versionName,
            versionCode = versionCode,
        )
    }
}
