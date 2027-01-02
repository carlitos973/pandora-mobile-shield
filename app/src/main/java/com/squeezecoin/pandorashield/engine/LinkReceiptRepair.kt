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
        if (staleDefaultSuspicious(row)) return true
        if (poisonedRedirector(row)) return true
        return row.reason.contains("Not verified yet") ||
            row.reason.contains("feeds loading") ||
            row.reason.contains("retry queued")
    }

    fun staleDefaultSuspicious(row: ReceiptEntity): Boolean {
        if (row.headline != "Suspicious" && row.gate != "HOLD") return false
        if (!HomeStats.isLinkScan(row)) return false
        val reason = row.reason
        val signal = reason.contains("Copycat of") ||
            reason.contains("NXDOMAIN") ||
            reason.contains("risky redirect") ||
            reason.contains("punycode") ||
            reason.replace("no scam-list hits", "").contains("scam-list hit") ||
            reason.contains("TLS") ||
            reason.contains("cert failed") ||
            Regex("""registered ([0-9]+) days ago""").find(reason)?.groupValues?.get(1)?.toIntOrNull()?.let { it < 30 } == true
        return !signal && reason.contains("no scam-list hits")
    }

    fun poisonedRedirector(row: ReceiptEntity): Boolean {
        if (!HomeStats.isLinkScan(row)) return false
        val host = Extractor.coalesceHost(row.subject)
        if (!Extractor.isRedirectorHost(host)) return false
        val subjectKey = Extractor.coalesceUrl(row.subject)
        val mentioned = Regex("""https?://[^\s·]+""").findAll(row.reason + " " + row.json).map { it.value.trimEnd('.', ',', ')') }
        return mentioned.any { link ->
            val linkHost = Extractor.coalesceHost(link)
            Extractor.isRedirectorHost(linkHost) && Extractor.coalesceUrl(link) != subjectKey
        }
    }

    fun staleLoadingReason(reason: String): Boolean =
        reason.contains("feeds loading") || reason.contains("retry queued")

    fun clearLoadingLabels(reason: String, headline: String, gate: String): String {
        if (headline == "Not verified yet" || gate == "INCOMPLETE") return reason
        if (headline == "No red flags found" || gate == "CLEAR") {
            return reason
                .replace(" · feeds loading", "")
                .replace("feeds loading · ", "")
                .replace(" · retry queued", "")
                .replace("retry queued · ", "")
                .trim()
        }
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
