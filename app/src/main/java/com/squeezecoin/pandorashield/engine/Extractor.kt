package com.squeezecoin.pandorashield.engine

/**
 * Pulls URLs, hostnames, Solana addresses and EVM addresses out of free text
 * (SMS, Telegram, X, WhatsApp, Signal, SimpleX, clipboard, share intents).
 */
object Extractor {
    private val URL_RE = Regex(
        """(?i)\b((?:https?://|www\.)[^\s<>"'\\]+|(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+(?:[a-z]{2,24})(?:/[^\s<>"'\\]*)?)""",
    )
    private val SOLANA_RE = Regex("""\b[1-9A-HJ-NP-Za-km-z]{32,44}\b""")
    private val EVM_RE = Regex("""\b0x[a-fA-F0-9]{40}\b""")
    private val TRAILING = charArrayOf('.', ',', ';', ':', ')', ']', '}', '!', '?', '"', '\'')

    fun extract(text: String?): List<ExtractedItem> {
        if (text.isNullOrBlank()) return emptyList()
        val out = LinkedHashMap<String, ExtractedItem>()
        URL_RE.findAll(text).forEach { m ->
            val cleaned = trimUrl(m.value)
            val host = hostOf(cleaned) ?: return@forEach
            if (looksLikeVersionOrNumber(host)) return@forEach
            out.putIfAbsent("url:$cleaned", ExtractedItem(ItemKind.URL, cleaned, m.value))
            out.putIfAbsent("dom:$host", ExtractedItem(ItemKind.DOMAIN, host, cleaned))
        }
        SOLANA_RE.findAll(text).forEach { m ->
            val v = m.value
            if (isSolanaAddress(v) && !looksLikeEnglishWord(v)) {
                out.putIfAbsent("sol:$v", ExtractedItem(ItemKind.SOLANA_ADDRESS, v))
            }
        }
        EVM_RE.findAll(text).forEach { m ->
            out.putIfAbsent("evm:${m.value.lowercase()}", ExtractedItem(ItemKind.EVM_ADDRESS, m.value))
        }
        return out.values.toList()
    }

    fun urls(text: String?): List<String> = extract(text).filter { it.kind == ItemKind.URL }.map { it.value }

    fun domains(text: String?): List<String> = extract(text).filter { it.kind == ItemKind.DOMAIN }.map { it.value }

    fun solanaAddresses(text: String?): List<String> =
        extract(text).filter { it.kind == ItemKind.SOLANA_ADDRESS }.map { it.value }

    fun isSolanaAddress(s: String?): Boolean {
        if (s.isNullOrBlank()) return false
        val t = s.trim()
        if (t.length !in 32..44) return false
        return t.all { it in BASE58 }
    }

    fun hostOf(urlOrHost: String): String? {
        var s = urlOrHost.trim()
        if (s.isEmpty()) return null
        s = s.removePrefix("http://").removePrefix("https://").removePrefix("HTTP://").removePrefix("HTTPS://")
        s = s.substringBefore('/').substringBefore('?').substringBefore('#')
        s = s.substringAfter('@')
        if (s.startsWith("[")) {
            val end = s.indexOf(']')
            if (end > 0) return s.substring(1, end).lowercase()
        }
        s = s.substringBefore(':')
        s = s.trim('.').lowercase()
        if (s.startsWith("www.")) s = s.removePrefix("www.")
        if (s.isEmpty() || s == "localhost") return s.ifEmpty { null }
        if (!s.contains('.') && !s.contains(':')) return null
        return s
    }

    fun normalizeHost(host: String): String {
        var h = host.trim().lowercase().trim('.')
        if (h.startsWith("www.")) h = h.removePrefix("www.")
        return h
    }

    private fun trimUrl(raw: String): String {
        var s = raw.trim()
        while (s.isNotEmpty() && s.last() in TRAILING) s = s.dropLast(1)
        if (s.startsWith("www.", ignoreCase = true)) s = "https://$s"
        return s
    }

    private fun looksLikeVersionOrNumber(host: String): Boolean {
        return host.matches(Regex("""^\d+(\.\d+)+$""")) && host.split('.').all { it.length <= 3 && it.toIntOrNull() != null && it.toInt() <= 255 }.not()
            && host.split('.').size <= 3 && host.split('.').all { (it.toIntOrNull() ?: 999) < 100 }
    }

    private fun looksLikeEnglishWord(s: String): Boolean {
        if (s.length < 32) return false
        val letters = s.count { it.isLetter() }
        val digits = s.count { it.isDigit() }
        return digits == 0 && letters == s.length && s.lowercase() == s
    }

    private const val BASE58 = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"
}
