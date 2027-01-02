package com.squeezecoin.pandorashield.engine

import com.squeezecoin.pandorashield.data.HomeStats
import com.squeezecoin.pandorashield.data.ReceiptEntity

/**
 * Older builds stored link rows as Not verified yet. Those rows are re-judged
 * through the current site engine so copycat and live checks can replace them.
 */
object LinkReceiptRepair {
    fun needsRejudge(row: ReceiptEntity): Boolean {
        if (!HomeStats.isLinkScan(row)) return false
        if (row.headline == "Not verified yet" || row.gate == "INCOMPLETE") return true
        return row.reason.contains("Not verified yet") ||
            row.reason.contains("feeds loading") ||
            row.reason.contains("retry queued")
    }

    fun staleLoadingReason(reason: String): Boolean =
        reason.contains("feeds loading") || reason.contains("retry queued")

    fun clearLoadingLabels(reason: String, headline: String, gate: String): String {
        if (headline == "Not verified yet" || gate == "INCOMPLETE") return reason
        return reason
            .replace(" · feeds loading", "")
            .replace("feeds loading · ", "")
            .replace("feeds loading", "")
            .replace(" · retry queued", "")
            .replace("retry queued · ", "")
            .replace("retry queued", "")
            .replace(" · Not verified yet", "")
            .replace("Not verified yet · ", "")
            .replace("  ", " ")
            .trim()
            .trim('·', ' ')
    }

    fun pending(rows: List<ReceiptEntity>): List<ReceiptEntity> = rows.filter { needsRejudge(it) }

    fun foundLink(url: String): FoundLink {
        Extractor.links(url).firstOrNull()?.let { return it }
        val host = Extractor.coalesceHost(url).ifBlank { url }
        return FoundLink(
            url = url,
            host = host,
            raw = url,
            http = url.startsWith("http://", ignoreCase = true),
            obfuscated = false,
            lookalike = SiteAllowlist.lookalike(host),
            punycode = host.contains("xn--"),
            shortener = false,
            ip = false,
        )
    }
}
