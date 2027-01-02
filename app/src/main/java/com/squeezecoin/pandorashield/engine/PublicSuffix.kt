package com.squeezecoin.pandorashield.engine

/**
 * Public Suffix List matcher. The bundled list is the full publicsuffix.org file,
 * so abused gTLDs such as .vip, .lol, .cfd, and .bond stay registrable.
 */
object PublicSuffix {
    private val rules: Rules by lazy { Rules.load() }

    fun isIp(host: String): Boolean {
        val parts = host.split('.')
        if (parts.size != 4) return false
        return parts.all { it.toIntOrNull() in 0..255 }
    }

    fun registrable(host: String): Boolean {
        val h = host.trim('.').lowercase()
        if (h.isEmpty() || !h.contains('.')) return false
        if (isIp(h)) return true
        val labels = h.split('.')
        if (labels.any { it.isEmpty() || it.length > 63 }) return false
        if (!labels.all { labelOk(it) || it.startsWith("xn--") }) return false
        return registrableDomain(h) != null
    }

    /** eTLD+1, or null when the host is itself a public suffix. */
    fun registrableDomain(host: String): String? {
        val h = host.trim('.').lowercase()
        if (h.isEmpty() || !h.contains('.')) return null
        if (isIp(h)) return h
        val labels = h.split('.')
        val suffixLen = publicSuffixLength(labels)
        if (suffixLen <= 0 || labels.size <= suffixLen) return null
        return labels.takeLast(suffixLen + 1).joinToString(".")
    }

    private fun publicSuffixLength(labels: List<String>): Int {
        val loaded = rules
        var best = 1
        for (i in labels.indices) {
            val candidate = labels.drop(i)
            val joined = candidate.joinToString(".")
            if (joined in loaded.exceptions) return candidate.size - 1
            if (joined in loaded.exact) best = maxOf(best, candidate.size)
            if (candidate.size >= 2) {
                val wildcard = "*." + candidate.drop(1).joinToString(".")
                if (wildcard in loaded.wildcards) best = maxOf(best, candidate.size)
            }
        }
        val tld = labels.last()
        if (tld !in loaded.exact && !tld.startsWith("xn--") && tld !in loaded.exceptions) {
            // Unknown TLD: treat the last label as the suffix so explicit URLs still parse.
            return 1
        }
        return best
    }

    private fun labelOk(label: String): Boolean =
        label.isNotEmpty() && label.all { it.isLetterOrDigit() || it == '-' } && !label.startsWith('-') && !label.endsWith('-')

    private class Rules(
        val exact: Set<String>,
        val wildcards: Set<String>,
        val exceptions: Set<String>,
    ) {
        companion object {
            fun load(): Rules {
                val exact = mutableSetOf<String>()
                val wild = mutableSetOf<String>()
                val exceptions = mutableSetOf<String>()
                val stream = PublicSuffix::class.java.classLoader?.getResourceAsStream("public_suffix_list.dat")
                    ?: PublicSuffix::class.java.getResourceAsStream("/public_suffix_list.dat")
                val lines = stream?.bufferedReader()?.readLines()
                    ?: java.io.File("src/main/resources/public_suffix_list.dat").takeIf { it.exists() }?.readLines()
                    ?: java.io.File("app/src/main/resources/public_suffix_list.dat").takeIf { it.exists() }?.readLines()
                    ?: emptyList()
                lines.forEach { raw ->
                    val line = raw.trim().lowercase()
                    if (line.isEmpty() || line.startsWith("//")) return@forEach
                    when {
                        line.startsWith("!") -> exceptions += line.removePrefix("!")
                        line.startsWith("*.") -> wild += line
                        else -> exact += line
                    }
                }
                return Rules(exact, wild, exceptions)
            }
        }
    }
}
