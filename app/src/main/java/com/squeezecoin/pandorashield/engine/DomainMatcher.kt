package com.squeezecoin.pandorashield.engine

/**
 * Suffix-aware domain matching for the DNS shield and link scanner.
 * Allow-list always wins. A rule `evil.example` matches `evil.example` and `login.evil.example`.
 */
object DomainMatcher {
    fun match(
        host: String,
        blocklist: Collection<String>,
        allowlist: Collection<String>,
    ): DomainMatch {
        val h = Extractor.normalizeHost(host)
        if (h.isEmpty()) return DomainMatch(false, false, null, null)
        val allow = allowlist.map { Extractor.normalizeHost(it) }.filter { it.isNotEmpty() }
        val block = blocklist.map { Extractor.normalizeHost(it) }.filter { it.isNotEmpty() }
        val allowedRule = allow.firstOrNull { matches(h, it) }
        if (allowedRule != null) {
            return DomainMatch(blocked = false, allowed = true, matchedRule = allowedRule, reason = "allow-list")
        }
        val blockedRule = block.firstOrNull { matches(h, it) }
        if (blockedRule != null) {
            return DomainMatch(
                blocked = true,
                allowed = false,
                matchedRule = blockedRule,
                reason = "Known scam / wallet-drainer domain ($blockedRule)",
            )
        }
        val heuristic = heuristic(h)
        if (heuristic != null) {
            return DomainMatch(blocked = true, allowed = false, matchedRule = heuristic, reason = heuristic)
        }
        return DomainMatch(false, false, null, null)
    }

    fun matches(host: String, rule: String): Boolean {
        val h = Extractor.normalizeHost(host)
        val r = Extractor.normalizeHost(rule)
        if (h.isEmpty() || r.isEmpty()) return false
        return h == r || h.endsWith(".$r")
    }

    fun heuristic(host: String): String? {
        val h = Extractor.normalizeHost(host)
        if (h.startsWith("xn--") || h.contains(".xn--")) {
            return "Punycode look-alike hostname"
        }
        val labels = h.split('.')
        val brandHits = BRANDS.filter { brand ->
            labels.any { label -> levenshtein(label, brand) in 1..2 && label != brand && label.length >= 4 }
        }
        if (brandHits.isNotEmpty() && SUSPICIOUS_TLDS.any { h.endsWith(".$it") || h.endsWith(it) }) {
            return "Look-alike of ${brandHits.first()} on a high-abuse TLD"
        }
        if (CLAIM_WORDS.any { h.contains(it) } && WALLET_WORDS.any { h.contains(it) }) {
            return "Claim/airdrop wording combined with a wallet brand"
        }
        if (CLAIM_WORDS.any { h.contains(it) } && SUSPICIOUS_TLDS.any { h.endsWith(".$it") }) {
            return "Claim/airdrop hostname on a high-abuse TLD"
        }
        return null
    }

    fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val prev = IntArray(b.length + 1) { it }
        val cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(cur[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            for (j in prev.indices) prev[j] = cur[j]
        }
        return prev[b.length]
    }

    val BRANDS = listOf(
        "phantom", "solflare", "jupiter", "raydium", "backpack", "magiceden",
        "opensea", "metamask", "coinbase", "binance", "ledger", "trezor",
        "squeeze", "xaman", "uniswap",
    )

    val WALLET_WORDS = listOf("phantom", "solflare", "wallet", "metamask", "ledger", "xaman")
    val CLAIM_WORDS = listOf("claim", "airdrop", "reward", "giveaway", "mint-live", "connect-wallet")
    val SUSPICIOUS_TLDS = listOf(
        "click", "zip", "mov", "country", "gq", "tk", "ml", "cf", "ga", "rest", "buzz", "top", "icu",
    )
}
