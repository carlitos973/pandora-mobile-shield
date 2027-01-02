package com.squeezecoin.pandorashield.engine

object SiteAllowlist {
    val HOSTS = setOf(
        "squeezecoinhq.com",
        "pandora.squeezecoinhq.com",
        "derby.squeezecoinhq.com",
        "google.com",
        "t.me",
        "discord.com",
        "discord.gg",
        "solana.com",
        "jup.ag",
        "meteora.ag",
        "phantom.app",
        "solflare.com",
        "coinbase.com",
        "instagram.com",
        "youtube.com",
        "x.com",
        "twitter.com",
        "tiktok.com",
        "facebook.com",
    )

    fun matches(host: String): Boolean {
        val h = Extractor.normalizeHost(host)
        return HOSTS.any { h == it || (it != "t.me" && h.endsWith(".$it")) }
    }

    fun lookalike(host: String): Boolean = lookalikeOf(host) != null

    fun lookalikeOf(host: String): String? {
        val h = Extractor.normalizeHost(host)
        if (matches(h)) return null
        val labels = h.split('.', '-')
        return (HOSTS + DomainMatcher.BRANDS).firstOrNull { brand ->
            val target = brand.substringBefore('.')
            if (target.length < 3) return@firstOrNull false
            labels.any { label ->
                label.length >= 4 && target.length >= 4 && label != target && (
                    DomainMatcher.levenshtein(label, target) == 1 || label.endsWith(target)
                    )
            } || labels.any { label -> label == target && !matches(h) }
                || labels.any { label -> label.split('-').any { part -> part == target } && !matches(h) }
        }
    }
}
