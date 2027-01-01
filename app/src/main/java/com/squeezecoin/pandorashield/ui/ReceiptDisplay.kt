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
fun splitVitalValue(value: String): Pair<String, String?> {
    val marker = " · "
    val index = value.indexOf(marker)
    if (index <= 0) return value to null
    val primary = value.substring(0, index).trim()
    val detail = value.substring(index + marker.length).trim()
    if (primary.isEmpty() || detail.isEmpty()) return value to null
    return primary to detail
}
