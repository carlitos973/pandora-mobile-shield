package com.squeezecoin.pandorashield.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import java.security.cert.X509Certificate
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection

/** Free live lookups for SiteVerdict. Failures are returned, never guessed as clean. */
class LiveSiteLookup(private val cacheDir: java.io.File? = null) : SiteLookup {
    private val dnsHttp = OkHttpClient.Builder()
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(2, TimeUnit.SECONDS)
        .callTimeout(2, TimeUnit.SECONDS)
        .build()
    private val http = OkHttpClient.Builder()
        .connectTimeout(2500, TimeUnit.MILLISECONDS)
        .readTimeout(2500, TimeUnit.MILLISECONDS)
        .callTimeout(3, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    @Volatile private var listHosts: Set<String> = emptySet()
    @Volatile private var whitelist: Set<String> = emptySet()
    @Volatile private var listLoadedAt = 0L
    @Volatile private var listsReady = false

    override suspend fun dns(host: String): DnsAnswer = withContext(Dispatchers.IO) {
        val urls = listOf(
            "https://cloudflare-dns.com/dns-query?name=$host&type=A",
            "https://dns.google/resolve?name=$host&type=A",
        )
        for (url in urls) {
            val body = get(url, "application/dns-json", dnsHttp) ?: continue
            return@withContext try {
                val json = JSONObject(body)
                val status = json.optInt("Status", -1)
                when (status) {
                    0 -> DnsAnswer(true, false, "resolved")
                    3 -> DnsAnswer(false, true, "NXDOMAIN")
                    else -> DnsAnswer(false, false, "DNS status $status", failed = true)
                }
            } catch (error: Exception) {
                DnsAnswer(false, false, error.message ?: "DNS parse failed", failed = true)
            }
        }
        DnsAnswer(false, false, "DNS lookup failed", failed = true)
    }

    override suspend fun redirects(url: String): RedirectAnswer = withContext(Dispatchers.IO) {
        val chain = mutableListOf<String>()
        var current = url
        val deadline = System.currentTimeMillis() + 3_000
        repeat(5) {
            if (System.currentTimeMillis() >= deadline) {
                return@withContext RedirectAnswer(chain, current, true, "redirect timeout")
            }
            chain += current
            val next = hop(current) ?: return@withContext RedirectAnswer(chain, current, false, chain.joinToString(" -> "))
            if (next == current) return@withContext RedirectAnswer(chain, current, false, chain.joinToString(" -> "))
            current = next
        }
        RedirectAnswer(chain, current, true, "more than 5 redirects")
    }

    override suspend fun rdap(host: String): RdapAnswer = withContext(Dispatchers.IO) {
        val body = get("https://rdap.org/domain/$host", "application/rdap+json")
            ?: return@withContext RdapAnswer(null, null, true, "RDAP failed")
        try {
            val json = JSONObject(body)
            val registrar = json.optJSONArray("entities")?.optJSONObject(0)?.optString("handle")
            val events = json.optJSONArray("events") ?: JSONArray()
            var registered: Instant? = null
            for (i in 0 until events.length()) {
                val event = events.getJSONObject(i)
                if (event.optString("eventAction") == "registration") {
                    registered = Instant.parse(event.getString("eventDate"))
                }
            }
            val age = registered?.let { ChronoUnit.DAYS.between(it, Instant.now()).toInt() }
            RdapAnswer(age, registrar, age == null, if (age == null) "RDAP age missing" else "registered $age days ago · ${registrar ?: "unknown registrar"}")
        } catch (error: Exception) {
            RdapAnswer(null, null, true, error.message ?: "RDAP parse failed")
        }
    }

    override suspend fun tls(host: String): TlsAnswer = withContext(Dispatchers.IO) {
        try {
            val conn = URL("https://$host").openConnection() as HttpsURLConnection
            conn.connectTimeout = 2500
            conn.readTimeout = 2500
            conn.connect()
            val cert = conn.serverCertificates.firstOrNull() as? X509Certificate
            conn.disconnect()
            if (cert == null) TlsAnswer(null, null, true, "no certificate")
            else TlsAnswer(cert.issuerX500Principal.name, cert.notBefore.toInstant().toString(), false, "issuer ${cert.issuerX500Principal.name} · issued ${cert.notBefore}")
        } catch (error: Exception) {
            TlsAnswer(null, null, true, error.message ?: "TLS failed")
        }
    }

    override suspend fun refreshFeeds() = withContext(Dispatchers.IO) {
        feedMutex.withLock { refreshLists() }
    }

    override fun feedsReady(): Boolean {
        loadCachedFeeds()
        return listsReady
    }

    override suspend fun lists(host: String): ListAnswer = withContext(Dispatchers.IO) {
        loadCachedFeeds()
        if (!listsReady) return@withContext ListAnswer(null, false, if (feedsLoading) "feeds loading" else "list unavailable")
        if (whitelist.any { host == it || host.endsWith(".$it") }) {
            return@withContext ListAnswer(null, true, "MetaMask whitelist")
        }
        val hit = listHosts.firstOrNull { listed(host, it) }
        ListAnswer(hit, true, if (hit == null) "no list hit" else "listed on $hit")
    }

    override suspend fun safeBrowsing(url: String, apiKey: String?): SafeBrowsingAnswer = withContext(Dispatchers.IO) {
        if (apiKey.isNullOrBlank()) return@withContext SafeBrowsingAnswer(false, "Safe Browsing not configured", skipped = true)
        val endpoint = "https://safebrowsing.googleapis.com/v4/threatMatches:find?key=$apiKey"
        val payload = JSONObject()
            .put("client", JSONObject().put("clientId", "pandora-mobile-shield").put("clientVersion", "4o"))
            .put(
                "threatInfo",
                JSONObject()
                    .put("threatTypes", JSONArray(listOf("MALWARE", "SOCIAL_ENGINEERING", "UNWANTED_SOFTWARE")))
                    .put("platformTypes", JSONArray(listOf("ANY_PLATFORM")))
                    .put("threatEntryTypes", JSONArray(listOf("URL")))
                    .put("threatEntries", JSONArray().put(JSONObject().put("url", url))),
            )
        val result = HttpJson.post(endpoint, payload.toString(), http)
        if (!result.ok) return@withContext SafeBrowsingAnswer(false, "Safe Browsing lookup failed")
        val hit = (result.json?.optJSONArray("matches")?.length() ?: 0) > 0
        SafeBrowsingAnswer(hit, if (hit) "Safe Browsing hit" else "Safe Browsing clean")
    }

    @Volatile private var feedsLoading = false
    @Volatile private var feedStatus = "feeds loading"
    private val feedMutex = Mutex()
    @Volatile internal var feedFetcher: (String) -> String? = { url -> get(url, "*/*") }

    internal fun markFeedsStaleForTest() {
        listLoadedAt = 0L
        listsReady = false
        cacheDir?.let { java.io.File(java.io.File(it, "scam-feeds"), "refreshed_at").writeText("1") }
    }

    internal fun cachedBlockedHosts(): Set<String> = listHosts
    internal fun cachedWhitelistHosts(): Set<String> = whitelist
    internal fun feedStatusLine(): String = feedStatus

    private fun loadCachedFeeds() {
        if (listsReady) return
        val dir = cacheDir?.let { java.io.File(it, "scam-feeds") } ?: return
        val stamp = java.io.File(dir, "refreshed_at")
        val fresh = stamp.takeIf { it.exists() }?.readText()?.toLongOrNull() ?: return
        if (System.currentTimeMillis() - fresh >= SiteVerdictEngine.CACHE_MS) return
        val cached = dir.listFiles()?.filter { it.name != "refreshed_at" }.orEmpty()
        val parsed = cached.map { parseFeed(it.name, it.readText()) }
        listHosts = parsed.flatMap { it.blocked }.toSet()
        whitelist = parsed.flatMap { it.allowed }.toSet()
        listsReady = true
        listLoadedAt = fresh
    }

    private fun restoreDiskFeeds(dir: java.io.File?) {
        if (dir == null) return
        val cached = dir.listFiles()?.filter { it.name != "refreshed_at" }.orEmpty()
        if (cached.isEmpty()) return
        val parsed = cached.map { parseFeed(it.name, it.readText()) }
        val blocked = parsed.flatMap { it.blocked }.toSet()
        val allowed = parsed.flatMap { it.allowed }.toSet()
        if (blocked.isEmpty() && allowed.isEmpty()) return
        listHosts = blocked
        whitelist = allowed
    }

    private fun refreshLists() {
        if (listsReady && System.currentTimeMillis() - listLoadedAt < SiteVerdictEngine.CACHE_MS) return
        val dir = cacheDir?.let { java.io.File(it, "scam-feeds").apply { mkdirs() } }
        val stamp = dir?.let { java.io.File(it, "refreshed_at") }
        val fresh = stamp?.takeIf { it.exists() }?.readText()?.toLongOrNull()
        if (dir != null && fresh != null && System.currentTimeMillis() - fresh < SiteVerdictEngine.CACHE_MS) {
            loadCachedFeeds()
            listsReady = true
            listLoadedAt = fresh
            return
        }
        feedsLoading = true
        feedStatus = "feeds loading"
        val hosts = mutableSetOf<String>()
        val allowed = mutableSetOf<String>()
        var any = false
        LIST_URLS.forEachIndexed { index, url ->
            val body = feedFetcher(url) ?: return@forEachIndexed
            any = true
            val parsed = parseFeed(url, body)
            hosts += parsed.blocked
            allowed += parsed.allowed
            dir?.let { java.io.File(it, "feed-$index.txt").writeText(body) }
        }
        val emptyDownload = hosts.isEmpty() && allowed.isEmpty()
        val hadGoodCache = listHosts.isNotEmpty() || whitelist.isNotEmpty()
        if (any && !(emptyDownload && hadGoodCache)) {
            whitelist = allowed
            listHosts = hosts
            listsReady = true
            listLoadedAt = System.currentTimeMillis()
            stamp?.writeText(listLoadedAt.toString())
            feedStatus = "feeds ready"
        } else {
            if (!hadGoodCache) restoreDiskFeeds(dir)
            val kept = listHosts.isNotEmpty() || whitelist.isNotEmpty()
            feedStatus = if (kept) "feeds kept previous cache" else "list unavailable"
            if (kept) listsReady = true
        }
        feedsLoading = false
    }

    private fun hop(url: String): String? {
        return try {
            val request = Request.Builder().url(url).head().build()
            http.newCall(request).execute().use { response ->
                if (response.code in 300..399) response.header("Location")?.let { resolve(url, it) } else null
            }
        } catch (_: Exception) {
            try {
                val request = Request.Builder().url(url).get().build()
                http.newCall(request).execute().use { response ->
                    if (response.code in 300..399) response.header("Location")?.let { resolve(url, it) } else null
                }
            } catch (error: Exception) {
                com.squeezecoin.pandorashield.engine.PandoraLog.i("PandoraLink", "redirect failed url=$url ${error.message}")
                null
            }
        }
    }

    private fun resolve(base: String, location: String): String =
        if (location.startsWith("http")) location else URL(URL(base), location).toString()

    private fun get(url: String, accept: String, client: OkHttpClient = http): String? {
        return try {
            val request = Request.Builder().url(url).header("Accept", accept).get().build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) null else response.body?.string()
            }
        } catch (error: Exception) {
            com.squeezecoin.pandorashield.engine.PandoraLog.i("PandoraLink", "fetch failed url=$url ${error.message}")
            null
        }
    }

    companion object {
        val LIST_URLS = listOf(
            "https://raw.githubusercontent.com/MetaMask/eth-phishing-detect/master/src/config.json",
            "https://raw.githubusercontent.com/scamsniffer/scam-database/main/blacklist/domains.json",
            "https://openphish.com/feed.txt",
            "https://urlhaus.abuse.ch/downloads/hostfile/",
            "https://data.phishtank.com/data/online-valid.csv",
        )

        fun listed(host: String, rule: String): Boolean {
            val h = host.lowercase().trim('.')
            val r = rule.lowercase().trim('.')
            return h == r || h.endsWith(".$r")
        }

        data class FeedHosts(val blocked: Set<String>, val allowed: Set<String> = emptySet())

        fun parseFeed(source: String, body: String): FeedHosts {
            val trimmed = body.trim()
            if (source.contains("eth-phishing-detect") || (trimmed.startsWith("{") && trimmed.contains("blacklist"))) {
                return parseMetaMask(trimmed)
            }
            if (source.contains("scamsniffer") || trimmed.startsWith("[")) {
                return FeedHosts(jsonHosts(trimmed))
            }
            return FeedHosts(hostsFrom(body))
        }

        fun parseMetaMask(body: String): FeedHosts {
            return try {
                val json = JSONObject(body)
                FeedHosts(blocked = jsonArrayHosts(json.optJSONArray("blacklist")), allowed = jsonArrayHosts(json.optJSONArray("whitelist")))
            } catch (_: Exception) {
                FeedHosts(emptySet())
            }
        }

        private fun jsonArrayHosts(array: org.json.JSONArray?): Set<String> {
            if (array == null) return emptySet()
            val out = mutableSetOf<String>()
            for (i in 0 until array.length()) {
                val value = array.optString(i).trim().lowercase()
                Extractor.hostOf(value)?.let { out += it }
            }
            return out
        }

        private fun jsonHosts(body: String): Set<String> {
            return try {
                if (body.startsWith("[")) jsonArrayHosts(JSONArray(body))
                else {
                    val json = JSONObject(body)
                    jsonArrayHosts(json.optJSONArray("blacklist") ?: json.optJSONArray("domains") ?: json.optJSONArray("blocklist"))
                }
            } catch (_: Exception) {
                emptySet()
            }
        }

        fun hostsFrom(body: String): Set<String> {
            val out = mutableSetOf<String>()
            val trimmed = body.trim()
            if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
                return parseFeed("", body).blocked
            } else {
                trimmed.lineSequence().forEach { line ->
                    val clean = line.substringBefore('#').trim()
                    if (clean.isEmpty()) return@forEach
                    Extractor.hostOf(clean.removePrefix("0.0.0.0 ").removePrefix("127.0.0.1 "))?.let { out += it }
                    Extractor.links(clean).forEach { out += it.host }
                }
            }
            return out
        }
    }
}
