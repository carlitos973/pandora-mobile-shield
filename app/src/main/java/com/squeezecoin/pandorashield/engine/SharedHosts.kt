package com.squeezecoin.pandorashield.engine

/** Hosts where the registrable domain belongs to a platform, not the tenant. */
object SharedHosts {
    val SUFFIXES = listOf(
        "storage.googleapis.com",
        "pages.dev",
        "vercel.app",
        "netlify.app",
        "github.io",
        "web.app",
        "firebaseapp.com",
        "workers.dev",
        "ipfs.io",
        "cloudflare-ipfs.com",
        "dweb.link",
        "gateway.pinata.cloud",
        "nftstorage.link",
        "w3s.link",
        "blogspot.com",
        "freedev.app",
        "webflow.io",
        "notion.site",
        "gitbook.io",
    )

    fun matches(host: String): Boolean {
        val h = Extractor.normalizeHost(host)
        return SUFFIXES.any { h == it || h.endsWith(".$it") }
    }
}
