package com.squeezecoin.pandorashield.ui

import com.google.common.truth.Truth.assertThat
import com.squeezecoin.pandorashield.engine.ScanCapture
import org.junit.Test

class ScanPaneStateTest {
    private val squeeze = "AmSLebuF5rPu1GeWswy9TV5baQtQzKVsGGrK5raEbunt"

    @Test
    fun newQrPhotoOrGalleryScanClearsCandidateTextAndResultCard() {
        val previous = ScanPaneState(
            text = squeeze,
            hit = ScanHit("ocr", listOf(squeeze), squeeze),
            inputSource = "ocr",
            showResult = true,
        )
        assertThat(ScanCapture.candidateLine(previous.hit!!.source, previous.hit!!.values)).startsWith("OCR:")

        val afterQr = previous.beginNewScan()
        assertCleared(afterQr)

        val afterPhoto = previous.applyHit(ScanHit("qr", listOf(squeeze), squeeze)).markChecked().beginNewScan()
        assertCleared(afterPhoto)

        val afterGallery = previous.beginNewScan()
        assertCleared(afterGallery)
    }

    @Test
    fun emptyOrFailedOcrClearsThePreviousCandidateAndPassCard() {
        val previous = ScanPaneState(
            text = squeeze,
            hit = ScanHit("ocr", listOf(squeeze), squeeze),
            inputSource = "ocr",
            showResult = true,
        )
        val empty = previous.afterEmptyOrFailedOcr()
        assertCleared(empty)
        assertThat(ScanCapture.ocrMessage(emptyList(), failed = false)).isEqualTo("No CA, link or transaction found")

        val failed = previous.afterEmptyOrFailedOcr()
        assertCleared(failed)
        assertThat(ScanCapture.ocrMessage(emptyList(), failed = true)).isEqualTo("Could not read that photo")
    }

    @Test
    fun successfulHitAfterAClearedScanShowsOnlyTheNewCandidate() {
        val cleared = ScanPaneState(
            text = squeeze,
            hit = ScanHit("ocr", listOf(squeeze), squeeze),
            inputSource = "ocr",
            showResult = true,
        ).beginNewScan()
        val next = cleared.applyHit(ScanHit("qr", listOf(squeeze), squeeze))
        assertThat(next.text).isEqualTo(squeeze)
        assertThat(next.hit?.source).isEqualTo("qr")
        assertThat(next.showResult).isFalse()
    }

    private fun assertCleared(state: ScanPaneState) {
        assertThat(state.text).isEmpty()
        assertThat(state.hit).isNull()
        assertThat(state.inputSource).isEqualTo("paste")
        assertThat(state.showResult).isFalse()
    }
}
