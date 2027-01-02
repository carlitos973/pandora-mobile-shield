package com.squeezecoin.pandorashield.engine

object SiteAllowlist {
    val HOSTS = setOf(
        "squeezecoinhq.com",
        "pandora.squeezecoinhq.com",
        "derby.squeezecoinhq.com",
        "discord.com",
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
        "roblox.com",
        "paypal.com",
        "apple.com",
        "microsoft.com",
        "amazon.com",
        "netflix.com",
        "steampowered.com",
        "steamcommunity.com",
        "dhl.com",
        "garena.com",
        "etherscan.io",
        "solscan.io",
        "bscscan.com",
        "sushi.com",
        "jito.network",
        "aptosfoundation.org",
        "orca.so",
        "coinmarketcap.com",
        "cloudflare.com",
        "stackoverflow.com",
        "whatsapp.com",
        "eff.org",
        "canada.ca",
    )

    fun matches(host: String): Boolean {
        val h = Extractor.normalizeHost(host)
        if (h == "google.com" || h.endsWith(".google.com")) {
            val shared = h == "sites.google.com" || h.endsWith(".sites.google.com") ||
                h == "docs.google.com" || h == "drive.google.com" || h == "forms.google.com" ||
                h == "script.google.com" || h.endsWith(".script.google.com")
            return !shared && (h == "google.com" || h == "www.google.com")
        }
        return HOSTS.any { h == it || h.endsWith(".$it") }
    }

    private val CONSUMER_BRANDS = listOf("roblox", "paypal", "apple", "microsoft", "amazon", "netflix", "steam", "dhl", "garena", "pubg")

    fun lookalike(host: String): Boolean = lookalikeOf(host) != null

    fun lookalikeOf(host: String): String? {
        OfficialBrands.ensureLoaded()
        val h = Extractor.normalizeHost(host)
        if (h == "youtu.be" || h == "t.co" || matches(h) || OfficialBrands.official(h)) return null
        OfficialBrands.impersonation(h)?.let { return it }
        val foldedHost = OfficialBrands.fold(h)
        val suffix = PublicSuffix.registrableDomain(h)?.substringAfter('.') ?: h.substringAfterLast('.')
        val labels = foldedHost.split('.', '-').filter { it != suffix && it !in suffix.split('.') }
        val targets = (HOSTS.map { it.substringBefore('.') } + DomainMatcher.BRANDS + OfficialBrands.snapshot().map { it.token } + CONSUMER_BRANDS)
            .map { it.lowercase() }
            .filter { it.length >= 3 }
            .distinct()
        val hit = targets.firstOrNull { target ->
            labels.any { label ->
                if (label == target) return@any true
                val folded = OfficialBrands.fold(label)
                val distance = DomainMatcher.levenshtein(folded, target)
                val limit = if (target.length >= 8) 2 else 1
                (folded.length >= 3 && folded.first() == target.first() && distance in 1..limit) ||
                    (target.length >= 5 && folded.endsWith(target) && folded.length - target.length in 1..3)
            }
        } ?: return null
        return HOSTS.firstOrNull { it.substringBefore('.') == hit }
            ?: OfficialBrands.snapshot().firstOrNull { it.token == hit }?.official?.firstOrNull()
            ?: hit
    }
}
