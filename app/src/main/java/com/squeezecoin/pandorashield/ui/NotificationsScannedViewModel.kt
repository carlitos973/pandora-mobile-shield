package com.squeezecoin.pandorashield.ui

import com.squeezecoin.pandorashield.data.HomeStatKind
import com.squeezecoin.pandorashield.data.HomeStats
import com.squeezecoin.pandorashield.data.ReceiptEntity

/** One row per scanned notification. Tap opens the receipt for that row. */
object NotificationsScannedViewModel {
    fun rows(receipts: List<ReceiptEntity>): List<ScanListRow> =
        HomeStats.rows(HomeStatKind.NOTIFICATIONS, receipts).map { row ->
            val result = HomeStats.notificationResult(row)
            ScanListRow(
                receiptId = row.receiptId,
                title = HomeStats.sourceApp(row),
                subtitle = row.subject,
                verdict = result,
                why = HomeStats.notificationWhy(row),
                retrying = result.contains("Not verified"),
            )
        }

    fun receipt(receipts: List<ReceiptEntity>, receiptId: String): ReceiptEntity? =
        receipts.firstOrNull { it.receiptId == receiptId }
}
