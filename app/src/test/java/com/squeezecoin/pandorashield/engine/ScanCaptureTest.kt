package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import org.json.JSONObject
import org.junit.Test

class ScanCaptureTest {
    private val squeeze = "AmSLebuF5rPu1GeWswy9TV5baQtQzKVsGGrK5raEbunt"

    @Test
    fun base58ValidatorAcceptsMintAndRejectsBadInputs() {
        assertThat(ScanCapture.isMint(squeeze)).isTrue()
        assertThat(ScanCapture.decodeBase58(squeeze)?.size).isEqualTo(32)
        assertThat(ScanCapture.isMint(squeeze.take(31))).isFalse()
        assertThat(ScanCapture.isMint(squeeze + "111")).isFalse()
        assertThat(ScanCapture.isMint("0" + squeeze.drop(1))).isFalse()
        assertThat(ScanCapture.isMint("O" + squeeze.drop(1))).isFalse()
        val shortDecode = "2".repeat(32)
        assertThat(ScanCapture.decodeBase58(shortDecode)?.size).isNotEqualTo(32)
        assertThat(ScanCapture.isMint(shortDecode)).isFalse()
    }

    @Test
    fun solanaUriExtractsMintOrRecipient() {
        val mint = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"
        assertThat(ScanCapture.fromQr("solana:$squeeze?amount=1&spl-token=$mint")).isEqualTo(mint)
        assertThat(ScanCapture.fromQr("solana:$squeeze")).isEqualTo(squeeze)
        assertThat(ScanCapture.fromQr(squeeze)).isEqualTo(squeeze)
        assertThat(ScanCapture.fromQr("https://squeezecoinhq.com/claim")).isEqualTo("https://squeezecoinhq.com/claim")
    }

    @Test
    fun ocrTextWithTwoCandidatesNeedsAPicker() {
        val other = "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263"
        val values = ScanCapture.fromOcr("pay $squeeze or $other")
        assertThat(values).containsExactly(squeeze, other).inOrder()
        assertThat(ScanCapture.candidateLine("ocr", values)).isEqualTo("OCR: 2 matches - tap to pick")
        assertThat(ScanCapture.candidateLine("qr", listOf(squeeze))).startsWith("QR: ")
    }

    @Test
    fun fullResCaptureUsesFileProviderUriOnlyWhenSaved() {
        assertThat(ScanCapture.FULL_RES_CAPTURE).isEqualTo("ocr-capture.jpg")
        assertThat(ScanCapture.acceptFullResCapture(true, "content://com.squeezecoin.pandorashield.debug.fileprovider/bug_reports/ocr-capture.jpg")).isTrue()
        assertThat(ScanCapture.acceptFullResCapture(false, "content://com.squeezecoin.pandorashield.debug.fileprovider/bug_reports/ocr-capture.jpg")).isFalse()
        assertThat(ScanCapture.acceptFullResCapture(true, null)).isFalse()
    }

    @Test
    fun recordedTwoLineSqueezeImageExtractsTheCa() {
        val recordedText = "\$SQUEEZE CA:\n$squeeze"
        val recordedLines = listOf("\$SQUEEZE CA:", squeeze)
        val values = ScanCapture.fromRecordedOcr(recordedText, recordedLines)
        assertThat(values).containsExactly(squeeze)
        assertThat(ScanCapture.fromOcr(recordedText)).containsExactly(squeeze)
        assertThat(ScanCapture.scanPreview(recordedText)).isEqualTo(recordedText)
        assertThat(ScanCapture.ocrMessage(values, failed = false)).isNull()
    }

    @Test
    fun ocrJoinsACaSplitAcrossLinesAndStripsSpacesWithoutSubstitutingLetters() {
        val split = squeeze.take(22) + "\n" + squeeze.drop(22)
        assertThat(ScanCapture.fromRecordedOcr(split, split.lines())).containsExactly(squeeze)
        val spaced = squeeze.take(10) + " " + squeeze.drop(10)
        assertThat(ScanCapture.fromOcr(spaced)).containsExactly(squeeze)
        val withLetterO = "O" + squeeze.drop(1)
        assertThat(ScanCapture.fromOcr(withLetterO)).doesNotContain(withLetterO)
        assertThat(ScanCapture.fromOcr(withLetterO)).doesNotContain(squeeze)
        assertThat(ScanCapture.isMint(withLetterO)).isFalse()
        assertThat(ScanCapture.fromOcr("0" + squeeze.drop(1))).doesNotContain(squeeze)
    }

    @Test
    fun fossScanStackUsesZxingAndTesseract() {
        val gradle = listOf(
            java.io.File("build.gradle.kts"),
            java.io.File("app/build.gradle.kts"),
        ).first { it.exists() }.readText()
        assertThat(ScanCapture.usesFossScanStack(gradle)).isTrue()
        assertThat(gradle).contains(ScanCapture.ZXING_CORE)
        assertThat(gradle).contains(ScanCapture.TESSERACT)
        assertThat(java.io.File("src/main/assets/tessdata/eng.traineddata").takeIf { it.exists() }
            ?: java.io.File("app/src/main/assets/tessdata/eng.traineddata")).isNotNull()
        val trained = listOf(
            java.io.File("src/main/assets/tessdata/eng.traineddata"),
            java.io.File("app/src/main/assets/tessdata/eng.traineddata"),
        ).first { it.exists() }
        assertThat(trained.length()).isGreaterThan(1_000_000)
    }

    @Test
    fun emptyOrFailedOcrShowsAClearMessage() {
        assertThat(ScanCapture.ocrMessage(emptyList(), failed = false)).isEqualTo("No CA, link or transaction found")
        assertThat(ScanCapture.ocrMessage(emptyList(), failed = true)).isEqualTo("Could not read that photo")
        assertThat(ScanCapture.ocrMessage(listOf(squeeze), failed = false)).isNull()
        assertThat(ScanCapture.NO_QR_HINT).contains("No QR in frame")
    }

    @Test
    fun receiptRecordsInputSourceWithoutChangingVerdict() {
        val json = ReceiptInputSource.stamp(JSONObject().put("gate", "PASS").put("verdict", "SAFE"), "qr")
        assertThat(json.getString("input_source")).isEqualTo("qr")
        assertThat(json.getString("gate")).isEqualTo("PASS")
        assertThat(json.getString("verdict")).isEqualTo("SAFE")
        val ocr = ReceiptInputSource.stamp(JSONObject().put("gate", "HOLD"), "ocr")
        val paste = ReceiptInputSource.stamp(JSONObject().put("gate", "HOLD"), "paste")
        assertThat(ocr.getString("input_source")).isEqualTo("ocr")
        assertThat(paste.getString("input_source")).isEqualTo("paste")
        assertThat(ocr.getString("gate")).isEqualTo(paste.getString("gate"))
    }
}
