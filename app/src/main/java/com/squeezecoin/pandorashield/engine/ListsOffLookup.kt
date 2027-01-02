package com.squeezecoin.pandorashield.engine

/** Same live checks, with downloaded and local list hits turned off. */
class ListsOffLookup(private val inner: SiteLookup) : SiteLookup {
    override suspend fun dns(host: String) = inner.dns(host)
    override suspend fun redirects(url: String) = inner.redirects(url)
    override suspend fun rdap(host: String) = inner.rdap(host)
    override suspend fun tls(host: String) = inner.tls(host)
    override suspend fun lists(host: String) = ListAnswer(null, true, "lists off")
    override suspend fun safeBrowsing(url: String, apiKey: String?) = inner.safeBrowsing(url, apiKey)
    override suspend fun page(url: String) = inner.page(url)
    override fun listVersion() = "lists-off"
    override fun feedsReady() = true
    override suspend fun refreshFeeds() = inner.refreshFeeds()
    override suspend fun awaitFeedReady() = inner.awaitFeedReady()
}
