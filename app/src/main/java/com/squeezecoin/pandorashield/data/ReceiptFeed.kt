package com.squeezecoin.pandorashield.data

/** Receipts tab filters. All Feed includes trusted calls, including Discord friends. */
object ReceiptFeed {
    fun visible(
        rows: List<ReceiptEntity>,
        showAll: Boolean,
        sourceFilter: String = "ALL",
        verdictFilter: String = "ALL",
        flaggedOnly: Boolean = false,
    ): List<ReceiptEntity> = rows.filter { row ->
        val feedOk = showAll || row.flagged || row.gate != "PASS"
        val sourceOk = sourceFilter == "ALL" || row.sourceKind == sourceFilter ||
            (sourceFilter == "NOTIFY" && row.sourceKind == "NOTIFY_ALL") ||
            (sourceFilter == "PSTN" && row.sourceKind == "PSTN_CALL") ||
            (sourceFilter == "VOIP" && row.sourceKind == "VOIP_CALL")
        val verdictOk = !showAll || verdictFilter == "ALL" || row.gate == verdictFilter
        val flagOk = !flaggedOnly || row.flagged
        feedOk && sourceOk && verdictOk && flagOk
    }
}
