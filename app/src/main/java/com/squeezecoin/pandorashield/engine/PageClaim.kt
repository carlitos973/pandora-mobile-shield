package com.squeezecoin.pandorashield.engine

data class PageAnswer(
    val title: String,
    val text: String,
    val failed: Boolean,
    val detail: String,
    val skipped: Boolean = false,
)

/** Reads a fetched HTML page without executing JavaScript. */
object PageClaim {
    private val CLAIM_WORDS = listOf(
        "airdrop", "checker", "claim", "allocation", "eligibility", "rewards", "genesis",
    )
    private val WALLET_MARKERS = listOf(
        "walletconnect", "web3modal", "reown", "appkit", "wallet-adapter",
        "window.ethereum", "eth_requestaccounts", "connect wallet",
    )

    fun visibleText(html: String): String {
        val title = Regex("(?is)<title[^>]*>(.*?)</title>").find(html)?.groupValues?.get(1).orEmpty()
        val metas = Regex("(?is)<meta[^>]+content=[\"']([^\"']+)[\"'][^>]*>").findAll(html).joinToString(" ") { it.groupValues[1] }
        val stripped = html
            .replace(Regex("(?is)<script[^>]*>.*?</script>"), " ")
            .replace(Regex("(?is)<style[^>]*>.*?</style>"), " ")
            .replace(Regex("(?is)<[^>]+>"), " ")
        return listOf(title, metas, stripped).joinToString(" ").replace(Regex("\\s+"), " ").trim()
    }

    fun title(html: String): String =
        Regex("(?is)<title[^>]*>(.*?)</title>").find(html)?.groupValues?.get(1)?.trim().orEmpty()

    fun walletAsk(html: String): Boolean {
        val blob = html.lowercase()
        return WALLET_MARKERS.any { blob.contains(it) }
    }

    fun claimWords(text: String): List<String> {
        val blob = text.lowercase()
        return CLAIM_WORDS.filter { blob.contains(it) }
    }

    fun brandClaim(text: String, brand: String): Boolean =
        text.contains(brand, ignoreCase = true) || text.contains(brand.replace(" ", ""), ignoreCase = true)

    fun walletDrainPage(html: String, host: String, brand: String?): Boolean {
        if (OfficialBrands.official(host)) return false
        val text = visibleText(html)
        val claimsBrand = brand != null && (brandClaim(text, brand) || brandClaim(html, brand))
        val words = claimWords(text + " " + html)
        return claimsBrand && words.isNotEmpty() && walletAsk(html)
    }
}
