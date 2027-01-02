package com.squeezecoin.pandorashield.engine

/**
 * Pulls URLs, hostnames, Solana addresses and EVM addresses out of free text
 * (SMS, Telegram, X, WhatsApp, Signal, SimpleX, clipboard, share intents).
 */
data class RevealedText(
    val text: String,
    val obfuscated: Boolean,
    val lookalike: Boolean,
)

data class FoundLink(
    val url: String,
    val host: String,
    val raw: String,
    val http: Boolean,
    val obfuscated: Boolean,
    val lookalike: Boolean,
    val punycode: Boolean,
    val shortener: Boolean,
    val ip: Boolean,
)

object Extractor {
    private val URL_RE = Regex(
        """(?i)\b((?:https?://|www\.)[^\s<>"'\\]+|(?:\d{1,3}\.){3}\d{1,3}(?::\d+)?(?:/[^\s<>"'\\]*)?|(?:[\p{L}0-9](?:[\p{L}0-9-]{0,61}[\p{L}0-9])?\.)+(?:[\p{L}]{2,24}|xn--[a-z0-9-]{2,59})(?:/[^\s<>"'\\]*)?)""",
    )
    private val SHORTENERS = setOf(
        "bit.ly", "t.co", "t.me", "telegram.me", "tinyurl.com", "goo.gl", "ow.ly", "is.gd", "buff.ly", "cutt.ly",
        "rebrand.ly", "shorturl.at", "rb.gy", "t.ly", "v.gd", "tiny.cc", "lnkd.in", "s.id", "trib.al",
        "youtu.be",
        "dub.sh", "short.io", "clck.ru", "linktr.ee", "bit.do", "x.gd", "cutt.us", "surl.li",
        "snip.ly", "bl.ink", "vk.cc", "b.link", "qrfy.io", "shorturl.asia",
    )

    fun isRedirectorHost(host: String): Boolean {
        val h = normalizeHost(host)
        return SHORTENERS.any { h == it || h.endsWith(".$it") }
    }
    private val ZERO_WIDTH = Regex("[\\u200B\\u200C\\u200D\\u2060\\uFEFF\\u00AD]")
    private val LOOKALIKE = mapOf(
        'а' to 'a', 'е' to 'e', 'о' to 'o', 'р' to 'p', 'с' to 'c', 'у' to 'y', 'х' to 'x',
        'А' to 'A', 'Е' to 'E', 'О' to 'O', 'Р' to 'P', 'С' to 'C', 'У' to 'Y', 'Х' to 'X',
        'і' to 'i', 'ї' to 'i', 'ј' to 'j', 'ѕ' to 's', 'һ' to 'h', 'ԁ' to 'd', 'ɡ' to 'g',
        'ο' to 'o', 'α' to 'a', 'ν' to 'v', 'ρ' to 'p', 'τ' to 't', 'υ' to 'u', 'χ' to 'x',
    )
    private val DOT_HOST = Regex("""(?i)\b([a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)\s+dot\s+([a-z]{2,24})\b""")
    private val DOT_STOP = setOf("the", "a", "an", "this", "that", "polka", "dot")
    private val SOLANA_RE = Regex("""\b[1-9A-HJ-NP-Za-km-z]{32,44}\b""")
    private val EVM_RE = Regex("""\b0x[a-fA-F0-9]{40}\b""")
    private val TRAILING = charArrayOf('.', ',', ';', ':', ')', ']', '}', '!', '?', '"', '\'')
    private val FILE_TLDS = setOf("db", "jpg", "jpeg", "png", "gif", "webp", "kts", "gradle", "json", "xml", "txt", "md", "apk", "pdf", "zip")

    fun reveal(text: String): RevealedText {
        var obfuscated = false
        var lookalike = false
        var s = text
        val stripped = ZERO_WIDTH.replace(s, "")
        if (stripped != s) {
            obfuscated = true
            s = stripped
        }
        if (s.any { LOOKALIKE.containsKey(it) }) lookalike = true
        val beforeScheme = s
        s = s.replace(Regex("(?i)hxxps://"), "https://").replace(Regex("(?i)hxxp://"), "http://")
        s = s.replace(Regex("(?i)hxxps\\[://]"), "https://").replace(Regex("(?i)hxxp\\[://]"), "http://")
        if (s != beforeScheme) obfuscated = true
        val dotted = s
            .replace(Regex("""(?i)\s*\[\.]\s*"""), ".")
            .replace(Regex("""(?i)\s*\(\.\)\s*"""), ".")
            .replace(Regex("""(?i)\s*\[dot]\s*"""), ".")
            .replace(Regex("""(?i)\s*\(dot\)\s*"""), ".")
            .replace(DOT_HOST) { match ->
                val label = match.groupValues[1]
                val tld = match.groupValues[2].lowercase()
                if (label.lowercase() in DOT_STOP || !PublicSuffix.registrable("$label.$tld")) match.value
                else "$label.$tld"
            }
            .replace(Regex("""\s+\.\s+"""), ".")
        if (dotted != s) obfuscated = true
        s = dotted.replace(Regex("""\.{2,}"""), ".")
        return RevealedText(s, obfuscated, lookalike)
    }

    fun links(text: String?): List<FoundLink> {
        if (text.isNullOrBlank()) return emptyList()
        val revealed = reveal(text)
        val out = LinkedHashMap<String, FoundLink>()
        URL_RE.findAll(revealed.text).forEach { m ->
            val raw = m.value
            if (insideEmail(revealed.text, m.range.first, m.range.last)) return@forEach
            val cleaned = trimUrl(raw)
            val host = hostOf(cleaned) ?: return@forEach
            val explicit = cleaned.startsWith("http://", true) || cleaned.startsWith("https://", true)
            if (!explicit && (!PublicSuffix.registrable(host) || host.substringAfterLast('.') in FILE_TLDS)) return@forEach
            if (looksLikeVersionOrNumber(host)) return@forEach
            val http = raw.startsWith("http://", true) || cleaned.startsWith("http://", true)
            val normalized = normalizeLink(cleaned, host)
            val puny = host.contains("xn--")
            out.putIfAbsent(
                normalized,
                FoundLink(
                    url = normalized,
                    host = host,
                    raw = raw,
                    http = http,
                    obfuscated = revealed.obfuscated,
                    lookalike = revealed.lookalike,
                    punycode = puny,
                    shortener = SHORTENERS.any { host == it || host.endsWith(".$it") },
                    ip = PublicSuffix.isIp(host),
                ),
            )
        }
        return out.values.toList()
    }

    fun extract(text: String?): List<ExtractedItem> {
        if (text.isNullOrBlank()) return emptyList()
        val out = LinkedHashMap<String, ExtractedItem>()
        links(text).forEach { link ->
            out.putIfAbsent("url:${link.url}", ExtractedItem(ItemKind.URL, link.url, link.raw))
            out.putIfAbsent("dom:${link.host}", ExtractedItem(ItemKind.DOMAIN, link.host, link.url))
        }
        val revealed = reveal(text).text
        SOLANA_RE.findAll(revealed).forEach { m ->
            val v = m.value
            if (isSolanaAddress(v) && !looksLikeEnglishWord(v)) {
                out.putIfAbsent("sol:$v", ExtractedItem(ItemKind.SOLANA_ADDRESS, v))
            }
        }
        EVM_RE.findAll(revealed).forEach { m ->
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
        if (s.any { it.code > 127 }) {
            s = runCatching { java.net.IDN.toASCII(s) }.getOrDefault(s).lowercase()
        }
        if (s.startsWith("www.")) s = s.removePrefix("www.")
        if (s.isEmpty() || s == "localhost") return s.ifEmpty { null }
        if (!s.contains('.') && !s.contains(':')) return null
        return s
    }

    fun normalizeHost(host: String): String {
        var h = host.trim().lowercase().trim('/')
        h = h.substringBefore('/').substringBefore('?').substringBefore('#')
        h = h.substringAfter('@')
        if (!h.startsWith("[") && !h.contains("::")) h = h.substringBefore(':')
        h = h.trim('.')
        if (h.any { it.code > 127 }) {
            h = runCatching { java.net.IDN.toASCII(h) }.getOrDefault(h)
        }
        if (h.startsWith("www.")) h = h.removePrefix("www.")
        return h
    }

    /** Host key used to coalesce and cache site checks. Subdomains stay distinct. */
    fun coalesceHost(urlOrHost: String): String {
        val host = hostOf(urlOrHost) ?: normalizeHost(urlOrHost)
        return normalizeHost(host)
    }

    /**
     * Cache and single-flight key. Redirectors keep the full URL so one short
     * link cannot reuse another short link's destination. Other hosts stay host-keyed.
     */
    fun verdictKey(url: String): String {
        val host = coalesceHost(url)
        return coalesceUrl(url)
    }

    /**
     * URL key with tracking parameters removed. Host normalization still applies.
     * Distinct hosts, including oginstagram.com vs instagram.com, stay distinct.
     */
    fun coalesceUrl(url: String): String {
        val trimmed = url.trim().trimEnd('/')
        val host = coalesceHost(trimmed)
        val withoutScheme = trimmed
            .removePrefix("https://").removePrefix("http://")
            .removePrefix("HTTPS://").removePrefix("HTTP://")
        val pathAndQuery = withoutScheme.substringAfter('/', missingDelimiterValue = "")
        val path = pathAndQuery.substringBefore('?').substringBefore('#').trimEnd('/')
        val query = pathAndQuery.substringAfter('?', missingDelimiterValue = "").substringBefore('#')
        val kept = query.split('&')
            .map { it.trim() }
            .filter { it.isNotEmpty() && !isTrackingParam(it.substringBefore('=')) }
        return buildString {
            append("https://").append(host)
            if (path.isNotEmpty()) append('/').append(path)
            if (kept.isNotEmpty()) append('?').append(kept.joinToString("&"))
        }
    }

    fun isTrackingParam(name: String): Boolean {
        val key = name.trim().lowercase()
        if (key.startsWith("utm_")) return true
        return key in TRACKING_PARAMS
    }

    private val TRACKING_PARAMS = setOf(
        "fbclid", "gclid", "gclsrc", "dclid", "si", "mc_cid", "mc_eid",
        "igshid", "igsh", "ref", "ref_src", "ref_url", "yclid", "msclkid",
        "_ga", "spm", "vero_id", "wickedid",
    )

    fun insideEmail(text: String, start: Int, end: Int): Boolean {
        if (start > 0 && (text[start - 1] == '@' || text[start - 1].isLetterOrDigit() || text[start - 1] == '.' || text[start - 1] == '_' || text[start - 1] == '%' || text[start - 1] == '+' || text[start - 1] == '-')) {
            val left = text.substring(0, start)
            val tokenStart = left.indexOfLast { it.isWhitespace() } + 1
            val token = text.substring(tokenStart, (end + 1).coerceAtMost(text.length))
            if (token.contains('@')) return true
        }
        val right = text.getOrNull(end + 1)
        if (right == '@') return true
        return false
    }

    private fun trimUrl(raw: String): String {
        var s = raw.trim()
        while (s.isNotEmpty() && s.last() in TRAILING) s = s.dropLast(1)
        if (s.startsWith("www.", ignoreCase = true)) s = "https://$s"
        return s
    }

    fun normalizeLink(cleaned: String, host: String): String {
        var s = cleaned.trim()
        val lower = s.lowercase()
        val path = when {
            lower.startsWith("https://") -> s.substring(8)
            lower.startsWith("http://") -> s.substring(7)
            else -> s
        }
        val authority = path.substringBefore('/')
        val port = authority.substringAfter(':', missingDelimiterValue = "").takeIf { it.all(Char::isDigit) && it.isNotEmpty() }
        val slash = path.indexOf('/')
        val rest = if (slash >= 0) path.substring(slash) else ""
        val scheme = if (lower.startsWith("http://")) "http" else "https"
        val portPart = if (port != null && port != "80" && port != "443") ":$port" else ""
        val shown = if (authority.lowercase().startsWith("www.")) "www.${host.lowercase()}" else host.lowercase()
        return "$scheme://$shown$portPart$rest".trimEnd('/')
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

    const val BASE58_ALPHABET = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"
    private const val BASE58 = BASE58_ALPHABET
}
