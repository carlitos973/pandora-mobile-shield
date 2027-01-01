package com.squeezecoin.pandorashield.ui

/**
 * Scan tab state. A new QR, photo, or gallery scan clears the previous
 * candidate, paste box, and verdict card, including empty or failed OCR.
 */
data class ScanPaneState(
    val text: String = "",
    val hit: ScanHit? = null,
    val inputSource: String = "paste",
    val showResult: Boolean = false,
) {
    fun beginNewScan(): ScanPaneState = ScanPaneState()

    fun applyHit(found: ScanHit): ScanPaneState = copy(
        text = found.selected,
        hit = found,
        inputSource = found.source,
        showResult = false,
    )

    fun editPaste(value: String): ScanPaneState = copy(
        text = value,
        inputSource = "paste",
    )

    fun pickCandidate(value: String): ScanPaneState {
        val current = hit ?: return copy(text = value)
        return copy(text = value, hit = current.copy(selected = value))
    }

    fun markChecked(): ScanPaneState = copy(showResult = true)

    fun afterEmptyOrFailedOcr(): ScanPaneState = beginNewScan()
}
