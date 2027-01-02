package com.squeezecoin.pandorashield.ui

import com.squeezecoin.pandorashield.data.HomeStatKind
import com.squeezecoin.pandorashield.data.HomeStats
import com.squeezecoin.pandorashield.data.ReceiptEntity

data class ScanListRow(
    val receiptId: String,
    val title: String,
    val subtitle: String,
    val verdict: String,
    val why: String,
    val retrying: Boolean,
)

/** One row per scanned link. Tap opens the receipt for that row. */
object LinksScannedViewModel {
    fun rows(receipts: List<ReceiptEntity>): List<ScanListRow> =
        HomeStats.rows(HomeStatKind.LINKS, receipts).map { row ->
            val verdict = HomeStats.linkVerdict(row)
            ScanListRow(
                receiptId = row.receiptId,
                title = row.subject,
                subtitle = "${HomeStats.sourceApp(row)} · ${HomeStats.linkSender(row)}",
                verdict = verdict,
                why = HomeStats.linkWhy(row),
                retrying = verdict == "Not verified yet",
            )
        }

    fun receipt(receipts: List<ReceiptEntity>, receiptId: String): ReceiptEntity? =
        receipts.firstOrNull { it.receiptId == receiptId }
}
