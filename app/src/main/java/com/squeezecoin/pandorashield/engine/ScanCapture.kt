package com.squeezecoin.pandorashield.engine

import java.util.Base64

/**
 * Turns a QR payload or OCR text into scan candidates.
 * A hit never starts a check by itself.
 */
object ScanCapture {
    private val BASE58_TOKEN = Regex("""[1-9A-HJ-NP-Za-km-z]{32,44}""")
    private val BASE64_TX = Regex("""[A-Za-z0-9+/]{80,}={0,2}""")

    fun decodeBase58(input: String): ByteArray? {
        val text = input.trim()
        if (text.isEmpty()) return null
        val alphabet = Extractor.BASE58_ALPHABET
        if (text.any { alphabet.indexOf(it) < 0 }) return null
        var zeros = 0
        while (zeros < text.length && text[zeros] == '1') zeros++
        val digits = IntArray(text.length) { alphabet.indexOf(text[it]) }
        val decoded = ArrayList<Int>()
        var start = zeros
        while (start < digits.size) {
            var carry = 0
            for (i in start until digits.size) {
                val value = digits[i] + carry * 58
                digits[i] = value / 256
                carry = value % 256
            }
            decoded += carry
            while (start < digits.size && digits[start] == 0) start++
        }
        val out = ByteArray(zeros + decoded.size)
        for (i in decoded.indices) out[zeros + i] = decoded[decoded.size - 1 - i].toByte()
        return out
    }

    fun isMint(value: String?): Boolean {
        if (value.isNullOrBlank()) return false
        val text = value.trim()
        if (text.length !in 32..44) return false
        val decoded = decodeBase58(text) ?: return false
        return decoded.size == 32
    }

    fun fromQr(raw: String): String? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        if (text.startsWith("solana:", ignoreCase = true)) return fromSolanaUri(text)
        if (isMint(text)) return text.trim()
        Extractor.links(text).firstOrNull()?.url?.let { return it }
        if (text.startsWith("https://", true) || text.startsWith("http://", true)) return text
        return null
    }

    fun fromSolanaUri(raw: String): String? {
        val body = raw.trim().removePrefix("solana:").removePrefix("SOLANA:")
        if (body.startsWith("https://", true) || body.startsWith("http://", true)) {
            return java.net.URLDecoder.decode(body, Charsets.UTF_8)
        }
        val recipient = body.substringBefore('?').substringBefore('/').trim()
        val query = body.substringAfter('?', missingDelimiterValue = "")
        val mint = query.split('&').firstNotNullOfOrNull { part ->
            val key = part.substringBefore('=')
            val value = part.substringAfter('=', missingDelimiterValue = "")
            value.takeIf { key.equals("spl-token", ignoreCase = true) && isMint(it) }
        }
        return mint ?: recipient.takeIf { isMint(it) }
    }

    fun fromOcr(text: String): List<String> = fromRecordedOcr(text, text.lines())

    /**
     * Recorded OCR output: full text plus each line. A CA split across
     * lines is recovered by joining lines and stripping whitespace only.
     * Base58 has no 0/O/I/l, so characters are never substituted.
     */
    fun fromRecordedOcr(text: String, lines: List<String>): List<String> {
        val out = linkedSetOf<String>()
        ocrHaystacks(text, lines).forEach { haystack -> collectOcr(haystack, out) }
        return out.toList()
    }

    fun ocrHaystacks(text: String, lines: List<String> = text.lines()): List<String> {
        val cleanedLines = lines.map { it.trim() }.filter { it.isNotEmpty() }
        return listOf(
            text,
            cleanedLines.joinToString("\n"),
            cleanedLines.joinToString(""),
            cleanedLines.joinToString(" "),
            text.replace(" ", ""),
            text.replace(WHITESPACE, ""),
            cleanedLines.joinToString("") { it.replace(WHITESPACE, "") },
        ).distinct()
    }

    fun scanPreview(text: String): String = text.take(200)

    const val ZXING_CORE = "com.google.zxing:core"
    const val TESSERACT = "cz.adaptech.tesseract4android:tesseract4android"

    fun usesFossScanStack(gradleText: String): Boolean =
        gradleText.contains(ZXING_CORE) &&
            gradleText.contains(TESSERACT) &&
            !gradleText.contains("mlkit") &&
            !gradleText.contains("play-services")

    private val WHITESPACE = Regex("\\s+")

    private fun collectOcr(text: String, out: MutableSet<String>) {
        BASE58_TOKEN.findAll(text).forEach { match ->
            if (isMint(match.value)) out += match.value
        }
        Extractor.links(text).forEach { out += it.url }
        BASE64_TX.findAll(text.replace(WHITESPACE, "")).forEach { match ->
            val decoded = runCatching { Base64.getDecoder().decode(match.value) }.getOrNull()
            if (decoded != null && decoded.size >= 64) out += match.value
        }
    }

    fun shortLabel(value: String): String {
        if (value.length <= 10) return value
        return value.take(4) + "…" + value.takeLast(4)
    }

    const val FULL_RES_CAPTURE = "ocr-capture.jpg"

    fun acceptFullResCapture(saved: Boolean, uri: String?): Boolean = saved && !uri.isNullOrBlank()

    const val EMPTY_OCR = "No CA, link or transaction found"
    const val OCR_FAILED = "Could not read that photo"
    const val NO_QR_HINT = "No QR in frame yet. Hold the code steady."

    fun ocrMessage(values: List<String>, failed: Boolean): String? = when {
        failed -> OCR_FAILED
        values.isEmpty() -> EMPTY_OCR
        else -> null
    }

    fun candidateLine(source: String, values: List<String>): String {
        if (values.isEmpty()) return ""
        if (source == "qr") return "QR: ${shortLabel(values.first())}"
        if (values.size > 1) return "OCR: ${values.size} matches - tap to pick"
        return "OCR: ${shortLabel(values.first())}"
    }
}
