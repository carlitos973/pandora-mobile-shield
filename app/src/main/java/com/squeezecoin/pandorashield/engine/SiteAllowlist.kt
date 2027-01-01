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
        "youtu.be",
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
        val label = h.substringBefore('.')
        return (HOSTS + DomainMatcher.BRANDS).firstOrNull { brand ->
            val target = brand.substringBefore('.')
            if (label == target || target.length < 4) return@firstOrNull false
            DomainMatcher.levenshtein(label, target) == 1 || (label.contains(target) && label != target)
        }
    }
}
