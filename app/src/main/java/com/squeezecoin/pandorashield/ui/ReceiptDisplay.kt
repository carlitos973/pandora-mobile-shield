package com.squeezecoin.pandorashield.ui

/** Split a receipt hash into two even lines for the monospace pill. */
fun receiptHashLines(hash: String): Pair<String, String> {
    if (hash.isEmpty()) return "" to ""
    val mid = (hash.length + 1) / 2
    return hash.take(mid) to hash.drop(mid)
}

/**
 * Split a compound vital such as "$8,823 · meteora · SjMB…tLjj"
 * into a primary amount and a secondary detail line.
 */
fun sourceLogLine(name: String, ok: Boolean, detail: String, coveredElsewhere: Boolean): String {
    if (ok) return "$name: ok"
    val rateLimited = detail.contains("429") || detail.contains("rate", ignoreCase = true)
    if (rateLimited && coveredElsewhere) {
        val fallback = when (name) {
            "GeckoTerminal" -> "DexScreener + RPC used"
            "DexScreener" -> "GeckoTerminal + RPC used"
            else -> "another source used"
        }
        return "$name: rate-limited, skipped ($fallback)"
    }
    if (rateLimited) return "$name: rate-limited"
    return "$name: unavailable"
}

fun compactHolders(count: Int): String {
    val value = count.toDouble()
    val abs = kotlin.math.abs(value)
    return when {
        abs >= 1_000_000_000 -> "~" + "%.2f".format(value / 1_000_000_000) + "B"
        abs >= 1_000_000 -> "~" + "%.2f".format(value / 1_000_000) + "M"
        abs >= 10_000 -> "~" + "%.1f".format(value / 1_000) + "K"
        else -> count.toString()
    }
}

fun splitVitalValue(value: String): Pair<String, String?> {
    val marker = " · "
    val index = value.indexOf(marker)
    if (index <= 0) return value to null
    val primary = value.substring(0, index).trim()
    val detail = value.substring(index + marker.length).trim()
    if (primary.isEmpty() || detail.isEmpty()) return value to null
    return primary to detail
}
